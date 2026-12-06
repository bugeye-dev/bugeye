import XCTest

@testable import Bugeye

final class PerfAttentionTests: XCTestCase {
    private let seen = Date(timeIntervalSince1970: 1_000)
    private let later = Date(timeIntervalSince1970: 2_000)

    private func entry(_ kind: CrashEntry.Kind, ms: Int? = nil, at time: Date) -> CrashEntry {
        CrashEntry(
            kind: kind, type: "t", message: nil, stackTrace: nil, threadName: nil, timestamp: time,
            details: ms.map { ["duration-ms": "\($0)"] } ?? [:])
    }

    func testOnlyAbnormalExitsAndLongFreezesCount() {
        let records = [
            entry(.abnormalExit, at: later), entry(.hang, ms: 700, at: later), entry(.hang, ms: 300, at: later),
            entry(.hang, at: later), entry(.uncaught, at: later), entry(.handledError, at: later)
        ]
        XCTAssertEqual(PerfAttention.unseen(records, since: seen), 3)
    }

    func testOnlyFreezesUnderTheThresholdAreShort() {
        XCTAssertTrue(PerfAttention.isShortFreeze(entry(.hang, ms: 300, at: later)))
        XCTAssertFalse(PerfAttention.isShortFreeze(entry(.hang, ms: 700, at: later)))
        XCTAssertFalse(PerfAttention.isShortFreeze(entry(.hang, at: later)))
        XCTAssertFalse(PerfAttention.isShortFreeze(entry(.abnormalExit, at: later)))
    }

    func testRecordsNotNewerThanTheLastLookAreSkipped() {
        let records = [entry(.abnormalExit, at: seen), entry(.abnormalExit, at: later)]
        XCTAssertEqual(PerfAttention.unseen(records, since: seen), 1)
        XCTAssertEqual(PerfAttention.unseen(records, since: .distantPast), 2)
    }

    func testMarkingSeenPersistsAndNeverMovesBack() {
        var saved: [Date] = []
        var clock = later
        let attention = PerfAttention(initial: seen, persist: { saved.append($0) }, now: { clock })
        attention.markSeen()
        clock = seen
        attention.markSeen()
        XCTAssertEqual(attention.seenAt, later)
        XCTAssertEqual(saved, [later])
    }
}
