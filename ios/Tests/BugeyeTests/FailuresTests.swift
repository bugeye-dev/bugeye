import XCTest

@testable import Bugeye

final class FailuresTests: XCTestCase {
    private func call(
        method: String = "GET", path: String, code: Int?, at seconds: TimeInterval, mocked: Bool = false,
        failed: Bool = false
    ) -> HttpExchange {
        var call = HttpExchange(
            request: {
                var request = URLRequest(url: URL(string: "https://example.test\(path)")!)
                request.httpMethod = method
                return request
            }(), requestBody: .absent, startedAt: Date(timeIntervalSince1970: seconds))
        call.statusCode = code
        call.state = failed ? .failed : .completed
        call.durationMs = 0
        if mocked { call.mockRuleName = "rule" }
        return call
    }

    private func crash(
        _ kind: CrashEntry.Kind, _ type: String, at seconds: TimeInterval, details: [String: String] = [:]
    )
        -> CrashEntry
    {
        CrashEntry(
            kind: kind, type: type, message: nil, stackTrace: nil, threadName: nil,
            timestamp: Date(timeIntervalSince1970: seconds), details: details)
    }

    func testOnlyThrownAnd5xxCallsAreFailures() {
        XCTAssertTrue(Failures.isFailure(call(path: "/a", code: 500, at: 0)))
        XCTAssertTrue(Failures.isFailure(call(path: "/a", code: nil, at: 0, failed: true)))
        XCTAssertFalse(Failures.isFailure(call(path: "/a", code: 404, at: 0)))
        XCTAssertFalse(Failures.isFailure(call(path: "/a", code: 200, at: 0)))
        XCTAssertFalse(Failures.isFailure(call(path: "/a", code: 500, at: 0, mocked: true)))
    }

    func testCrashesFreezesExitsAndHandledErrorsAreFailures() {
        for kind in [CrashEntry.Kind.uncaught, .crash, .hang, .abnormalExit, .handledError] {
            XCTAssertTrue(Failures.isFailure(crash(kind, "T", at: 0)), "\(kind)")
        }
        XCTAssertFalse(Failures.isFailure(crash(.breadcrumb, "T", at: 0)))
        XCTAssertFalse(Failures.isFailure(crash(.diagnostic, "T", at: 0)))
        XCTAssertFalse(Failures.isFailure(crash(.handledError, "T", at: 0, details: ["outcome": "suppressed"])))
    }

    func testTheActivityBadgeCountsOnlyFailures() {
        XCTAssertNil(crashBadge((0..<10).map { crash(.breadcrumb, "Tap", at: Double($0)) }))
        let records = [
            crash(.uncaught, "NSRangeException", at: 0),
            crash(.hang, "Freeze", at: 1),
            crash(.breadcrumb, "Tap", at: 2),
            crash(.diagnostic, "MetricKit", at: 3),
            crash(.handledError, "Decoding", at: 4, details: ["outcome": "suppressed"])
        ]
        XCTAssertEqual(crashBadge(records), "2 crashes")
        XCTAssertEqual(crashBadge([crash(.handledError, "Decoding", at: 0)]), "1 crash")
    }

    func testThePeekTakesTheLastThreeNewestFirstAcrossCallsAndCrashes() {
        let calls = [
            call(method: "POST", path: "/cart?x=1", code: 500, at: 10), call(path: "/ok", code: 200, at: 50),
            call(path: "/old", code: 503, at: 5), call(path: "/missing", code: 404, at: 60)
        ]
        let crashes = [crash(.crash, "IllegalStateException", at: 30), crash(.breadcrumb, "Breadcrumb", at: 70)]
        let recent = Failures.recent(calls: calls, crashes: crashes)
        XCTAssertEqual(recent.map(\.line), ["Crash: IllegalStateException", "POST /cart", "GET /old"])
        XCTAssertEqual(recent.map(\.code), [nil, "500", "503"])
    }

    func testThePeekIsEmptyWithNoFailures() {
        XCTAssertTrue(Failures.recent(calls: [call(path: "/a", code: 200, at: 0)], crashes: []).isEmpty)
    }

    func testATransportErrorReadsERR() {
        let failure = Failures.failure(call(method: "PUT", path: "/avatar", code: nil, at: 0, failed: true))
        XCTAssertEqual(failure?.code, "ERR")
        XCTAssertEqual(failure?.line, "PUT /avatar")
    }

    func testTheTallyCountsEachFailureOnceAndNotWhileOpen() {
        var tally = FailureTally(since: Date(timeIntervalSince1970: 100))
        let a = Failures.failure(call(path: "/a", code: 500, at: 110))!
        let b = Failures.failure(call(path: "/b", code: 502, at: 120))!
        tally.observe([a], counting: true)
        tally.observe([a], counting: true)
        XCTAssertEqual(tally.count, 1)
        tally.observe([a, b], counting: false)
        XCTAssertEqual(tally.count, 1)
        tally.observe([a, b], counting: true)
        XCTAssertEqual(tally.count, 1, "b was seen while the panel was open")
        tally.clear()
        XCTAssertEqual(tally.count, 0)
    }

    func testFailuresFromBeforeLaunchNeverCount() {
        var tally = FailureTally(since: Date(timeIntervalSince1970: 100))
        tally.observe([Failures.failure(crash(.abnormalExit, "Killed", at: 50))!], counting: true)
        XCTAssertEqual(tally.count, 0)
    }

    func testTheBadgeReadsNinePlusPastNine() {
        XCTAssertEqual(BubbleView.badgeText(for: 3), "3")
        XCTAssertEqual(BubbleView.badgeText(for: 9), "9")
        XCTAssertEqual(BubbleView.badgeText(for: 10), "9+")
    }
}
