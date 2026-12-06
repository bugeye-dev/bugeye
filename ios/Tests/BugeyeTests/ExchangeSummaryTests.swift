import XCTest

@testable import Bugeye

final class ExchangeSummaryTests: XCTestCase {
    private func call(_ path: String, at seconds: TimeInterval, code: Int? = 200, ms: Int? = 100) -> HttpExchange {
        var call = HttpExchange(
            request: URLRequest(url: URL(string: "https://example.test\(path)")!), requestBody: .absent,
            startedAt: Date(timeIntervalSince1970: seconds))
        call.statusCode = code
        call.durationMs = ms
        call.state = .completed
        return call
    }

    func testFailureAndSlowAreSeparateFilters() {
        XCTAssertTrue(ExchangeFilter.failed.includes(call("/a", at: 0, code: 404)))
        XCTAssertFalse(ExchangeFilter.failed.includes(call("/a", at: 0, code: 200)))
        XCTAssertTrue(ExchangeFilter.slow.includes(call("/a", at: 0, ms: 1_000)))
        XCTAssertFalse(ExchangeFilter.slow.includes(call("/a", at: 0, ms: 999)))
    }

    func testDurationReadsInMillisecondsThenSeconds() {
        XCTAssertEqual(HttpExchange.formatDuration(182), "182 ms")
        XCTAssertEqual(HttpExchange.formatDuration(1_238), "1.24 s")
    }

    func testCallsGroupByMinuteNewestFirst() {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "UTC")!
        let calls = [call("/c", at: 130), call("/b", at: 70), call("/a", at: 10)]
        let groups = MinuteGroup.group(calls, calendar: calendar)
        XCTAssertEqual(groups.map { $0.calls.map(\.path) }, [["/c"], ["/b"], ["/a"]])
        let same = MinuteGroup.group([call("/y", at: 50), call("/x", at: 10)], calendar: calendar)
        XCTAssertEqual(same.count, 1)
        XCTAssertEqual(same[0].calls.count, 2)
    }
}
