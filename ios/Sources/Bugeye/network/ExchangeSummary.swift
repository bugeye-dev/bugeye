import Foundation

extension HttpExchange {
    /// A call that errored or answered 4xx or 5xx.
    var isFailure: Bool { state == .failed || errorDescription != nil || (statusCode ?? 0) >= 400 }

    static let slowThresholdMs = 1_000

    /// One second or more, the slow line on the call's timing.
    var isSlow: Bool { (durationMs ?? 0) >= Self.slowThresholdMs }

    /// "182 ms" under a second, "1.24 s" above.
    static func formatDuration(_ ms: Int) -> String {
        ms < 1_000 ? "\(ms) ms" : String(format: "%.2f s", Double(ms) / 1_000)
    }

    /// The grouping key for the list: calls in the same minute share it.
    func minuteStart(calendar: Calendar = .current) -> Date {
        calendar.dateInterval(of: .minute, for: startedAt)?.start ?? startedAt
    }
}

enum ExchangeFilter: Hashable, CaseIterable {
    case all, failed, slow, mocked

    func includes(_ call: HttpExchange) -> Bool {
        switch self {
        case .all: return true
        case .failed: return call.isFailure
        case .slow: return call.isSlow
        case .mocked: return call.isMocked
        }
    }
}

struct MinuteGroup: Identifiable, Equatable {
    let start: Date
    let calls: [HttpExchange]
    var id: Date { start }

    /// Newest-first calls in, consecutive runs of one minute out.
    static func group(_ calls: [HttpExchange], calendar: Calendar = .current) -> [MinuteGroup] {
        var groups: [MinuteGroup] = []
        for call in calls {
            let start = call.minuteStart(calendar: calendar)
            if let last = groups.last, last.start == start {
                groups[groups.count - 1] = MinuteGroup(start: start, calls: last.calls + [call])
            } else {
                groups.append(MinuteGroup(start: start, calls: [call]))
            }
        }
        return groups
    }

    static func == (lhs: MinuteGroup, rhs: MinuteGroup) -> Bool {
        lhs.start == rhs.start && lhs.calls.map(\.id) == rhs.calls.map(\.id)
    }
}
