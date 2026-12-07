import Foundation

/// A call or crash the bubble cares about: shown in the peek and counted by the new-failure signal.
struct BugeyeFailure: Identifiable, Equatable {
    enum Source: Equatable {
        case call(UUID)
        case crash(UUID)
    }

    let source: Source
    let timestamp: Date
    /// The status code for a call, `ERR` when it threw; nil for a crash.
    let code: String?
    /// `POST /cart` or `Crash: IllegalStateException`.
    let line: String
    var freeze = false

    var id: UUID {
        switch source {
        case .call(let id), .crash(let id): return id
        }
    }
}

enum Failures {
    /// A call that threw or came back 5xx. Mocked calls and 4xx responses are not failures.
    static func isFailure(_ call: HttpExchange) -> Bool {
        guard !call.isMocked else { return false }
        return call.state == .failed || call.errorDescription != nil || (call.statusCode ?? 0) >= 500
    }

    /// A crash, freeze, abnormal exit or handled error. Suppressed records, diagnostics and breadcrumbs are not.
    static func isFailure(_ crash: CrashEntry) -> Bool {
        switch crash.kind {
        case .uncaught, .crash, .hang, .abnormalExit, .handledError: return crash.details["outcome"] != "suppressed"
        case .diagnostic, .breadcrumb: return false
        }
    }

    static func failure(_ call: HttpExchange) -> BugeyeFailure? {
        guard isFailure(call) else { return nil }
        let path = call.path.split(separator: "?", maxSplits: 1, omittingEmptySubsequences: false).first.map(
            String.init)
        let at = call.startedAt.addingTimeInterval(Double(call.durationMs ?? 0) / 1_000)
        return BugeyeFailure(
            source: .call(call.id), timestamp: at, code: call.statusText, line: "\(call.method) \(path ?? call.path)")
    }

    static func failure(_ crash: CrashEntry) -> BugeyeFailure? {
        guard isFailure(crash) else { return nil }
        return BugeyeFailure(
            source: .crash(crash.id), timestamp: crash.timestamp, code: nil,
            line: "\(label(crash.kind)): \(crash.type)",
            freeze: crash.kind == .hang)
    }

    static func found(calls: [HttpExchange], crashes: [CrashEntry]) -> [BugeyeFailure] {
        calls.compactMap(failure) + crashes.compactMap(failure)
    }

    static func all(calls: [HttpExchange], crashes: [CrashEntry]) -> [BugeyeFailure] {
        found(calls: calls, crashes: crashes).sorted { $0.timestamp > $1.timestamp }
    }

    /// The last `limit` failures, calls and crashes merged by time, newest first.
    static func recent(calls: [HttpExchange], crashes: [CrashEntry], limit: Int = 3) -> [BugeyeFailure] {
        Array(all(calls: calls, crashes: crashes).prefix(limit))
    }

    private static func label(_ kind: CrashEntry.Kind) -> String {
        switch kind {
        case .uncaught, .crash: return "Crash"
        case .hang: return "Freeze"
        case .abnormalExit: return "Killed"
        case .handledError: return "Error"
        case .diagnostic, .breadcrumb: return "Report"
        }
    }
}

/// Counts failures recorded since the panel was last open, each once.
struct FailureTally {
    private(set) var count = 0
    private var seen = Set<UUID>()
    private let since: Date

    /// Failures stamped before `since` (the last launch's crashes, loaded from disk) never count.
    init(since: Date) { self.since = since }

    /// Takes in what is recorded now. While the panel is open the failures are marked seen without counting.
    mutating func observe(_ failures: [BugeyeFailure], counting: Bool) {
        for failure in failures where seen.insert(failure.id).inserted {
            if counting, failure.timestamp >= since { count += 1 }
        }
    }

    mutating func clear() { count = 0 }
}
