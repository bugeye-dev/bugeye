import Foundation
import Combine

struct CrashEntry: Identifiable, Equatable {
    enum Kind: String {
        /// Uncaught NSException, caught in-process.
        case uncaught = "UNCAUGHT"
        /// Crash reported by MetricKit on a later launch.
        case crash = "CRASH"
        /// An error the app caught and chose to log (`Bugeye.logCrash`). The app kept running.
        case handledError = "HANDLED"
        /// Hang, CPU or disk-write exception reported by MetricKit.
        case diagnostic = "DIAGNOSTIC"
        case breadcrumb = "BREADCRUMB"
        /// Main thread unresponsive >= 250 ms, caught live by HangWatcher with its stack.
        case hang = "FREEZE"
        /// The previous session ended in the foreground with no clean exit and no exception:
        /// a Swift crash, an out-of-memory kill or a watchdog kill (ExitWatch).
        case abnormalExit = "KILLED"

        /// The spec v1 name written to disk.
        var specName: String {
            switch self {
            case .uncaught: return "uncaught"
            case .crash: return "crash"
            case .handledError: return "handledError"
            case .diagnostic: return "diagnostic"
            case .breadcrumb: return "breadcrumb"
            case .hang: return "hang"
            case .abnormalExit: return "abnormalExit"
            }
        }

        init?(specName: String) {
            guard let kind = Self.allSpec.first(where: { $0.specName == specName }) else { return nil }
            self = kind
        }

        private static let allSpec: [Kind] = [.uncaught, .crash, .handledError, .diagnostic, .breadcrumb, .hang, .abnormalExit]
    }

    /// A UUID, never a per-launch counter: these records outlive the process.
    var id = UUID()
    let kind: Kind
    let type: String
    let message: String?
    let stackTrace: String?
    let threadName: String?
    let timestamp: Date
    /// Extra context, e.g. MetricKit's last screen and whether a call was active.
    var details: [String: String] = [:]

    /// The record with its message and stack trace held to 64 KiB each.
    func capped() -> CrashEntry {
        CrashEntry(id: id, kind: kind, type: type,
                   message: FieldCap.truncate(message, toBytes: FieldCap.message),
                   stackTrace: FieldCap.truncate(stackTrace, toBytes: FieldCap.stackTrace),
                   threadName: threadName, timestamp: timestamp, details: details)
    }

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

// MARK: - Spec v1 coding

extension CrashEntry: Codable {
    private enum Keys: String, CodingKey { case id, timestamp, kind, type, message, stackTrace, thread, details }

    /// Spec v1 record. A record that fails any rule here is skipped by the reader.
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: Keys.self)
        let rawKind = try c.decode(String.self, forKey: .kind)
        guard let kind = Kind(specName: rawKind) else {
            throw DecodingError.dataCorruptedError(forKey: .kind, in: c, debugDescription: "unknown kind")
        }
        self.init(id: try c.decodeUUID(forKey: .id),
                  kind: kind,
                  type: try c.decode(String.self, forKey: .type),
                  message: try c.decodeIfPresent(String.self, forKey: .message),
                  stackTrace: try c.decodeIfPresent(String.self, forKey: .stackTrace),
                  threadName: try c.decodeIfPresent(String.self, forKey: .thread),
                  timestamp: try c.decodeInstant(forKey: .timestamp),
                  details: try c.decodeIfPresent([String: String].self, forKey: .details) ?? [:])
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: Keys.self)
        try c.encode(SpecJSON.string(id), forKey: .id)
        try c.encode(SpecJSON.milliseconds(timestamp), forKey: .timestamp)
        try c.encode(kind.specName, forKey: .kind)
        try c.encode(type, forKey: .type)
        try c.encodeIfPresent(message, forKey: .message)
        try c.encodeIfPresent(stackTrace, forKey: .stackTrace)
        try c.encodeIfPresent(threadName, forKey: .thread)
        if !details.isEmpty { try c.encode(details, forKey: .details) }
    }
}

/// The crash log (`crashes.jsonl`). All state lives on `BugeyeStorage.criticalQueue`, apart from the
/// bulk stores, so the crash path never waits behind them; `records` is the main-actor mirror,
/// published after each change.
final class CrashLog: ObservableObject {
    static let shared = CrashLog(fileURL: BugeyeStorage.fileURL("crashes.jsonl"),
                                 legacyFileURL: BugeyeStorage.legacyDirectory?.appendingPathComponent("bugeye_exceptions.jsonl"))
    static let capacity = 200
    /// Fatal entries are the last to go: while the log is over capacity, non-fatal entries
    /// (breadcrumbs, handled errors, hangs, diagnostics) are evicted first, oldest first. The
    /// newest `fatalReserve` fatal entries are therefore never pushed out by anything else.
    static let fatalReserve = 50

    /// One line of the file. `entry` is nil for a line this build does not understand (an unknown
    /// `kind`): it is kept as raw bytes, counts toward the cap, is trimmed by position like any
    /// unprotected record, and is copied byte-for-byte when the file is rewritten.
    struct StoredLine {
        let entry: CrashEntry?
        let raw: Data
        var isFatal: Bool { entry?.isFatal ?? false }
    }

    /// Newest first. Published on main; the file is the source of truth across launches.
    @Published private(set) var records: [CrashEntry] = []
    /// Why new entries are not being saved, if they are not. Published on main after the load.
    @Published private(set) var readOnlyReason: ReadOnlyReason?

    private let file: SpecFile?
    private let legacyFileURL: URL?
    private var observer: NSObjectProtocol?
    private var queue: DispatchQueue { BugeyeStorage.criticalQueue }
    /// On `criticalQueue` only. Newest first, mirrors the file.
    private var lines: [StoredLine] = []
    /// On `criticalQueue` only. True when the file holds more than `capacity` lines or a corrupt
    /// line, or an entry could not be written: the next write rewrites the whole file.
    private var needsRewrite = false
    /// On `criticalQueue` only. True when an entry is in memory but could not be written.
    private var hasUnsaved = false

    /// Tests pass their own file; the app uses `shared`. Loading starts at once, off the main thread.
    init(fileURL: URL?, legacyFileURL: URL? = nil) {
        file = fileURL.map { SpecFile(url: $0, format: "bugeye/crash-log") }
        self.legacyFileURL = legacyFileURL
        BugeyeStorage.criticalQueue.async { [self] in load() }
        observer = BugeyeStorage.reloadWhenProtectedDataAvailable(on: BugeyeStorage.criticalQueue) { [weak self] in self?.retryLoad() }
    }

    deinit { if let observer { NotificationCenter.default.removeObserver(observer) } }

    /// Waits for pending I/O. Tests only.
    func flush() { BugeyeStorage.flushCritical() }

    /// Records an entry. Asynchronous, except `synchronous: true` for the crash path, where the
    /// process is about to die and the line must be on disk before this returns. Safe from any
    /// thread; never call it from a signal handler.
    func record(_ record: CrashEntry, synchronous: Bool = false) {
        let entry = record.capped()
        if synchronous {
            BugeyeStorage.criticalSync { apply(entry) }
        } else {
            queue.async { [self] in apply(entry) }
        }
    }

    func breadcrumb(_ message: String) {
        record(CrashEntry(kind: .breadcrumb, type: "Breadcrumb", message: message, stackTrace: nil,
                          threadName: Self.currentThreadName, timestamp: Date()))
    }

    func clear() {
        queue.async { [self] in
            lines = []
            needsRewrite = false
            hasUnsaved = false
            file?.remove()
            publish()
        }
    }

    static var currentThreadName: String {
        if Thread.isMainThread { return "main" }
        if let name = Thread.current.name, !name.isEmpty { return name }
        return String(cString: __dispatch_queue_get_label(nil))
    }

    // MARK: - On the critical queue

    /// The records as of now, newest first. Call on `criticalQueue` only.
    var recordsOnQueue: [CrashEntry] { lines.compactMap(\.entry) }

    /// Adds an entry from code already running on `criticalQueue`.
    func recordOnQueue(_ entry: CrashEntry) { apply(entry.capped()) }

    private func load() {
        guard let file else { return }
        if let legacyFileURL { LegacyMigration.migrateCrashes(from: legacyFileURL, to: file) }
        merge(file.readLines())
    }

    /// Protected data became available: read again if the first read failed, and write what was
    /// recorded in the meantime.
    private func retryLoad() {
        guard let file, file.readOnlyReason == .unreadable else { return }
        merge(file.readLines())
    }

    private func merge(_ read: SpecFile.LinesRead) {
        if case .loaded(let raws) = read {
            let decoder = SpecJSON.makeDecoder()
            var loaded: [StoredLine] = []
            var droppedCorrupt = false
            for raw in raws {
                do {
                    loaded.append(StoredLine(entry: try decoder.decode(CrashEntry.self, from: raw).capped(), raw: raw))
                } catch {
                    // An unknown kind is newer content: keep its bytes. Anything else (a torn last
                    // line, bad JSON, a missing field) is corrupt and is dropped on the next rewrite.
                    if NotUnderstood.isUnknownValue(error) {
                        loaded.append(StoredLine(entry: nil, raw: raw))
                    } else {
                        droppedCorrupt = true
                    }
                }
            }
            needsRewrite = needsRewrite || droppedCorrupt || loaded.count > Self.capacity
            var onDisk = Array(loaded.reversed())
            Self.trim(&onDisk, isFatal: \.isFatal)
            // Anything recorded before the load finished is already in `lines`, newest first.
            lines = lines + onDisk
            Self.trim(&lines, isFatal: \.isFatal)
        }
        // Entries recorded while the file could not be read are in `lines` only: write them now.
        if file?.readOnlyReason == nil, hasUnsaved { writeAll() }
        publish()
    }

    private func apply(_ entry: CrashEntry) {
        let raw = Self.line(for: entry) ?? Data()
        lines.insert(StoredLine(entry: entry, raw: raw), at: 0)
        let before = lines.count
        Self.trim(&lines, isFatal: \.isFatal)
        if let file {
            if before > lines.count || needsRewrite {
                writeAll()
            } else if !raw.isEmpty {
                // Refused or failed: the next successful write rewrites the whole file.
                if !file.append(line: raw) {
                    needsRewrite = true
                    hasUnsaved = true
                }
            }
        }
        publish()
    }

    /// Rewrites the file from `lines`: every kept line byte-for-byte, understood or not.
    private func writeAll() {
        guard let file else { return }
        let written = file.rewrite(lines: lines.reversed().map(\.raw).filter { !$0.isEmpty })
        needsRewrite = !written
        hasUnsaved = !written
    }

    /// Brings `list` (newest first) back to `capacity`.
    /// Everything except the newest `fatalReserve` fatal entries ages out together, oldest first,
    /// whatever its kind: a long crash history must not stop new breadcrumbs and handled errors
    /// from being recorded. `list` is newest first.
    static func trim(_ list: inout [CrashEntry]) {
        trim(&list, isFatal: \.isFatal)
    }

    /// The same rule for any element type, so lines kept as raw bytes (not understood) are
    /// trimmed by position as unprotected records.
    static func trim<Element>(_ list: inout [Element], isFatal: (Element) -> Bool) {
        guard list.count > capacity else { return }
        var protected = Set<Int>()
        for (index, element) in list.enumerated() where isFatal(element) && protected.count < fatalReserve {
            protected.insert(index)
        }
        var excess = list.count - capacity
        var evicted = Set<Int>()
        for index in list.indices.reversed() where excess > 0 && !protected.contains(index) {
            evicted.insert(index)
            excess -= 1
        }
        for index in list.indices.reversed() where excess > 0 && protected.contains(index) {
            evicted.insert(index)
            excess -= 1
        }
        list = list.enumerated().filter { !evicted.contains($0.offset) }.map(\.element)
    }

    private static func line(for record: CrashEntry) -> Data? {
        try? SpecJSON.makeEncoder().encode(record)
    }

    private func publish() {
        let snapshot = lines.compactMap(\.entry)
        let reason = file?.readOnlyReason
        DispatchQueue.main.async {
            self.records = snapshot
            self.readOnlyReason = reason
        }
    }
}
