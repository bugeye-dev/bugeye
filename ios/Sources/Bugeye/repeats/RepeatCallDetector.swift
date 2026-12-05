import Foundation

struct RepeatGroup: Identifiable, Equatable {
    let key: String
    let method: String
    let path: String
    let calls: [HttpExchange]
    let isBurst: Bool

    var id: String { key }
    var latestStart: Date { calls.last?.startedAt ?? .distantPast }

    static func == (lhs: RepeatGroup, rhs: RepeatGroup) -> Bool {
        lhs.key == rhs.key && lhs.isBurst == rhs.isBurst && lhs.calls.map(\.id) == rhs.calls.map(\.id)
    }
}

enum RepeatCallDetector {
    static let burstWindow: TimeInterval = 1.0

    // The query is kept, so paging through `?page=1`, `?page=2` isn't a duplicate.
    static func key(for transaction: HttpExchange) -> String {
        "\(transaction.method) \(transaction.path)"
    }

    static func groups(in transactions: [HttpExchange]) -> [RepeatGroup] {
        // A redirect hop carries the original request and start time, so it would pair with its final response as a zero-gap burst.
        let candidates = transactions.filter { !$0.isRedirectHop }
        let grouped = Dictionary(grouping: candidates, by: key(for:))
        return grouped.compactMap { key, calls -> RepeatGroup? in
            guard calls.count >= 2, let first = calls.first else { return nil }
            let ordered = calls.sorted { $0.startedAt < $1.startedAt }
            let isBurst = zip(ordered, ordered.dropFirst()).contains { earlier, later in
                later.startedAt.timeIntervalSince(earlier.startedAt) <= burstWindow
            }
            return RepeatGroup(key: key, method: first.method, path: first.path,
                                          calls: ordered, isBurst: isBurst)
        }
        .sorted { lhs, rhs in
            if lhs.isBurst != rhs.isBurst { return lhs.isBurst }
            if lhs.calls.count != rhs.calls.count { return lhs.calls.count > rhs.calls.count }
            if lhs.latestStart != rhs.latestStart { return lhs.latestStart > rhs.latestStart }
            return lhs.key < rhs.key
        }
    }
}
