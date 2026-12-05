import Foundation
import Combine

struct CrashEntry: Identifiable, Codable, Equatable {
    enum Kind: String, Codable {
        /// Uncaught NSException, caught in-process.
        case uncaught = "UNCAUGHT"
        /// Crash reported by MetricKit on a later launch.
        case crash = "CRASH"
        /// An error the app caught and chose to log (`Bugeye.logCrash`). The app kept running.
        case handledError = "HANDLED"
        /// Hang, CPU or disk-write exception reported by MetricKit.
        case diagnostic = "DIAGNOSTIC"
        case breadcrumb = "BREADCRUMB"
        /// Main thread unresponsive ≥ 250 ms, caught live by HangWatcher with its stack.
        case hang = "FREEZE"
        /// The previous session ended in the foreground with no clean exit and no exception:
        /// a Swift crash, an out-of-memory kill or a watchdog kill (ExitWatch).
        case abnormalExit = "KILLED"
    }

    /// A UUID, never a per-launch counter: these records outlive the process, and a counter that
    /// restarts each launch would produce duplicate list ids.
    var id = UUID()
    let kind: Kind
    let type: String
    let message: String?
    let stackTrace: String?
    let threadName: String?
    let timestamp: Date
    /// Extra context, e.g. MetricKit's last screen and whether a call was active.
    var details: [String: String] = [:]

    /// Entries that record the app actually dying. Eviction keeps these over everything else.
    var isFatal: Bool {
        switch kind {
        case .uncaught, .crash, .abnormalExit: return true
        case .handledError, .diagnostic, .breadcrumb, .hang: return false
        }
    }

    /// The outcome label, ("crashed the app", "breadcrumb").
    var outcome: String {
        switch kind {
        case .uncaught: return "crashed the app"
        case .crash: return "crashed the app (MetricKit, next launch)"
        case .handledError: return "handled error, app kept running"
        case .diagnostic: return "reported by MetricKit"
        case .breadcrumb: return "breadcrumb"
        case .hang: return "froze the app"
        case .abnormalExit: return "app died in the foreground"
        }
    }

    func matches(query: String) -> Bool {
        let needle = query.trimmingCharacters(in: .whitespaces)
        guard !needle.isEmpty else { return true }
        return [type, message ?? "", kind.rawValue, outcome].contains { $0.range(of: needle, options: .caseInsensitive) != nil }
    }
}

final class CrashLog: ObservableObject {
    static let shared = CrashLog(fileURL: CrashLog.defaultFileURL)
    static let capacity = 200
    /// Fatal entries are the last to go: while the log is over capacity, non-fatal entries
    /// (breadcrumbs, handled errors, hangs, diagnostics) are evicted first, oldest first. The
    /// newest `fatalReserve` fatal entries are therefore never pushed out by anything else.
    static let fatalReserve = 50

    /// Newest first. Published on main; the persisted copy is the source of truth across launches.
    @Published private(set) var records: [CrashEntry] = []

    private let lock = NSLock()
    /// Guarded by `lock`. Newest first.
    private var stored: [CrashEntry] = []
    private let fileURL: URL?

    private static let encoder: JSONEncoder = {
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .millisecondsSince1970
        return encoder
    }()

    private static let decoder: JSONDecoder = {
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .millisecondsSince1970
        return decoder
    }()

    private static var defaultFileURL: URL? {
        guard let directory = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first else {
            return nil
        }
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        return directory.appendingPathComponent("bugeye_exceptions.jsonl")
    }

    /// Tests pass their own file; the app uses `shared`.
    init(fileURL: URL?) {
        self.fileURL = fileURL
        stored = Self.load(from: fileURL)
        records = stored
    }

    /// Synchronous: on the crash path the process is about to die, so the line must be on disk
    /// before this returns. Safe from any thread; never call it from a signal handler.
    func record(_ record: CrashEntry) {
        lock.lock()
        stored.insert(record, at: 0)
        let overflow = stored.count > Self.capacity
        if overflow {
            trimLocked()
        }
        persistLocked(appending: overflow ? nil : record)
        lock.unlock()
        publish()
    }

    /// Brings `stored` (newest first) back to `capacity`. Must be called with `lock` held.
    private func trimLocked() {
        while stored.count > Self.capacity {
            if let victim = stored.lastIndex(where: { !$0.isFatal }) {
                stored.remove(at: victim)
            } else {
                // Only fatal entries remain, and capacity exceeds the reserve: drop the oldest.
                stored.removeLast()
            }
        }
    }

    func breadcrumb(_ message: String) {
        record(CrashEntry(kind: .breadcrumb, type: "Breadcrumb", message: message, stackTrace: nil,
                                       threadName: Self.currentThreadName, timestamp: Date()))
    }

    func clear() {
        lock.lock()
        stored.removeAll()
        if let fileURL { try? FileManager.default.removeItem(at: fileURL) }
        lock.unlock()
        publish()
    }

    static var currentThreadName: String {
        if Thread.isMainThread { return "main" }
        if let name = Thread.current.name, !name.isEmpty { return name }
        return String(cString: __dispatch_queue_get_label(nil))
    }

    // MARK: - Persistence (JSON Lines, oldest first on disk)

    /// Appends one line while under the cap; once the cap is reached every add rewrites the file,
    /// so it never holds more than `capacity` lines. Must be called with `lock` held.
    private func persistLocked(appending record: CrashEntry?) {
        guard let fileURL else { return }
        if let record, let line = Self.line(for: record),
           let handle = try? FileHandle(forWritingTo: fileURL) {
            handle.seekToEndOfFile()
            handle.write(line)
            handle.closeFile()
            return
        }
        let lines = stored.reversed().compactMap(Self.line(for:))
        try? Data(lines.joined()).write(to: fileURL, options: .atomic)
    }

    private static func line(for record: CrashEntry) -> Data? {
        guard var data = try? encoder.encode(record) else { return nil }
        data.append(0x0A)
        return data
    }

    private static func load(from url: URL?) -> [CrashEntry] {
        guard let url, let data = try? Data(contentsOf: url) else { return [] }
        // A torn last line (the process died mid-write) is skipped, not fatal.
        let decoded = data.split(separator: 0x0A).compactMap { try? decoder.decode(CrashEntry.self, from: Data($0)) }
        return Array(decoded.reversed().prefix(capacity))
    }

    /// Reads the latest state on main rather than passing a snapshot along: two threads recording
    /// at once could otherwise publish out of order and leave the older list on screen.
    private func publish() {
        let update = {
            self.lock.lock()
            let latest = self.stored
            self.lock.unlock()
            self.records = latest
        }
        if Thread.isMainThread {
            update()
        } else {
            DispatchQueue.main.async(execute: update)
        }
    }
}

// MARK: - Sources
