import Foundation

/// Remembers when the Performance screen was last open, for the hub badge.
final class PerfAttention: ObservableObject {
    static let shared = PerfAttention(
        initial: BugeyeStorage.preferences.object(forKey: key) as? Date,
        persist: { BugeyeStorage.preferences.set($0, forKey: key) })

    /// Freezes shorter than this are recorded but do not raise the badge.
    static let badgeThreshold: TimeInterval = 0.7
    private static let key = "perf.seenAt"

    @Published private(set) var seenAt: Date

    private let persist: (Date) -> Void
    private let now: () -> Date

    init(initial: Date?, persist: @escaping (Date) -> Void, now: @escaping () -> Date = Date.init) {
        seenAt = initial ?? .distantPast
        self.persist = persist
        self.now = now
    }

    func markSeen() {
        let at = now()
        guard at > seenAt else { return }
        seenAt = at
        persist(at)
    }

    /// Abnormal exits and freezes of 700 ms or more. Handled errors and short freezes say nothing about health.
    static func unseen(_ records: [CrashEntry], since seenAt: Date) -> Int {
        records.filter { $0.timestamp > seenAt && isSerious($0) }.count
    }

    /// A freeze with a readable duration under the badge threshold; one with no duration counts as serious.
    static func isShortFreeze(_ record: CrashEntry) -> Bool {
        guard record.kind == .hang else { return false }
        return !isSerious(record)
    }

    private static func isSerious(_ record: CrashEntry) -> Bool {
        switch record.kind {
        case .abnormalExit: return true
        case .hang:
            // No readable duration counts as serious.
            guard let milliseconds = record.details["duration-ms"].flatMap(Double.init) else { return true }
            return milliseconds >= badgeThreshold * 1000
        default: return false
        }
    }
}
