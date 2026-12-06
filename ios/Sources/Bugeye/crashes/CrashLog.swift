import Foundation
import Combine

struct CrashEntry: Identifiable, Equatable {
    enum Kind: String {
        case uncaught = "UNCAUGHT"
        case crash = "CRASH"
        case handledError = "HANDLED"
        case diagnostic = "DIAGNOSTIC"
        case breadcrumb = "BREADCRUMB"
        case hang = "FREEZE"
        /// Foreground exit with no clean exit and no exception: Swift crash, OOM or watchdog kill.
        case abnormalExit = "KILLED"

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

        /// The detail screen's title.
        var detailTitle: String { self == .abnormalExit ? "Abnormal exit" : rawValue.capitalized }

        init?(specName: String) {
            guard let kind = Self.allSpec.first(where: { $0.specName == specName }) else { return nil }
            self = kind
        }

        private static let allSpec: [Kind] = [
            .uncaught, .crash, .handledError, .diagnostic, .breadcrumb, .hang, .abnormalExit
        ]
    }

    /// A UUID, never a per-launch counter: these records outlive the process.
    var id = UUID()
    let kind: Kind
    let type: String
    let message: String?
    let stackTrace: String?
    let threadName: String?
    let timestamp: Date
    var details: [String: String] = [:]

    /// Message and stack trace are held to 64 KiB each.
    func capped() -> CrashEntry {
        CrashEntry(
            id: id, kind: kind, type: type,
            message: FieldCap.truncate(message, toBytes: FieldCap.message),
            stackTrace: FieldCap.truncate(stackTrace, toBytes: FieldCap.stackTrace),
            threadName: threadName, timestamp: timestamp, details: details)
    }

    /// Records of the app dying. Eviction keeps these over everything else.
    var isFatal: Bool {
        switch kind {
        case .uncaught, .crash, .abnormalExit: return true
        case .handledError, .diagnostic, .breadcrumb, .hang: return false
        }
    }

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
        return [type, message ?? "", kind.rawValue, outcome].contains {
            $0.range(of: needle, options: .caseInsensitive) != nil
        }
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
            throw UnknownContentError(field: "kind", value: rawKind)
        }
        self.init(
            id: try c.decodeUUID(forKey: .id),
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

/// State lives on `criticalQueue`, apart from bulk stores, so the crash path never waits.
final class CrashLog: ObservableObject {
    static let shared = CrashLog(
        fileURL: BugeyeStorage.fileURL("crashes.jsonl"),
        legacyFileURL: BugeyeStorage.legacyDirectory?.appendingPathComponent("bugeye_exceptions.jsonl"))
    static let capacity = 200
    /// The newest `fatalReserve` fatal entries are never pushed out by non-fatal ones.
    static let fatalReserve = 50

    /// A line with an unknown `kind` is kept as raw bytes and copied back as is on rewrite.
    struct StoredLine {
        let entry: CrashEntry?
        let raw: Data
        var isFatal: Bool { entry?.isFatal ?? false }
    }

    @Published private(set) var records: [CrashEntry] = []
    @Published private(set) var readOnlyReason: ReadOnlyReason?

    private let file: SpecFile?
    private let legacyFileURL: URL?
    private var observer: NSObjectProtocol?
    private var queue: DispatchQueue { BugeyeStorage.criticalQueue }
    /// On `criticalQueue` only.
    private var lines: [StoredLine] = []
    /// On `criticalQueue` only. True when the next write must rewrite the whole file.
    private var needsRewrite = false
    /// On `criticalQueue` only. True when an entry is in memory but not on disk.
    private var hasUnsaved = false

    init(fileURL: URL?, legacyFileURL: URL? = nil) {
        file = fileURL.map { SpecFile(url: $0, format: "bugeye/crash-log") }
        self.legacyFileURL = legacyFileURL
        BugeyeStorage.criticalQueue.async { [self] in load() }
        observer = BugeyeStorage.reloadWhenProtectedDataAvailable(on: BugeyeStorage.criticalQueue) { [weak self] in
            self?.retryLoad()
        }
    }

    deinit { if let observer { NotificationCenter.default.removeObserver(observer) } }

    func flush() { BugeyeStorage.flushCritical() }

    /// Async, except `synchronous: true` for the crash path. Never call it from a signal handler.
    func record(_ record: CrashEntry, synchronous: Bool = false) {
        let entry = record.capped()
        if synchronous {
            BugeyeStorage.criticalSync { apply(entry) }
        } else {
            queue.async { [self] in apply(entry) }
        }
    }

    func breadcrumb(_ message: String) {
        record(
            CrashEntry(
                kind: .breadcrumb, type: "Breadcrumb", message: message, stackTrace: nil,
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

    /// Call on `criticalQueue` only.
    var recordsOnQueue: [CrashEntry] { lines.compactMap(\.entry) }

    func recordOnQueue(_ entry: CrashEntry) { apply(entry.capped()) }

    private func load() {
        guard let file else { return }
        if let legacyFileURL { LegacyMigration.migrateCrashes(from: legacyFileURL, to: file) }
        merge(file.readLines())
    }

    /// Protected data is readable now: retry a failed read and write what piled up.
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
                    // An unknown kind is newer content, so keep its bytes. Anything else is corrupt and dropped.
                    if error is UnknownContentError {
                        loaded.append(StoredLine(entry: nil, raw: raw))
                    } else {
                        droppedCorrupt = true
                    }
                }
            }
            needsRewrite = needsRewrite || droppedCorrupt || loaded.count > Self.capacity
            var onDisk = Array(loaded.reversed())
            Self.trim(&onDisk, isFatal: \.isFatal)
            lines = lines + onDisk
            Self.trim(&lines, isFatal: \.isFatal)
        }
        // Entries recorded while the file was unreadable live only in `lines`, so write them now.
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

    private func writeAll() {
        guard let file else { return }
        let written = file.rewrite(lines: lines.reversed().map(\.raw).filter { !$0.isEmpty })
        needsRewrite = !written
        hasUnsaved = !written
    }

    /// Everything but the newest `fatalReserve` fatal entries ages out together, oldest first.
    static func trim(_ list: inout [CrashEntry]) {
        trim(&list, isFatal: \.isFatal)
    }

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
        let reason = file?.noticeReason
        DispatchQueue.main.async {
            self.records = snapshot
            self.readOnlyReason = reason
        }
    }
}
