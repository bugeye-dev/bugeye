import XCTest
@testable import Bugeye

final class StatusToneTests: XCTestCase {
    private func exchange(_ code: Int?, state: HttpExchange.State = .completed) -> HttpExchange {
        var call = HttpExchange(request: URLRequest(url: URL(string: "https://x.test/a")!), requestBody: .absent)
        call.statusCode = code
        call.state = state
        return call
    }

    func testToneFollowsTheStatusClass() {
        XCTAssertEqual(exchange(204).statusTone, .success)
        XCTAssertEqual(exchange(302).statusTone, .muted)
        XCTAssertEqual(exchange(404).statusTone, .warning)
        XCTAssertEqual(exchange(503).statusTone, .error)
    }

    func testFailuresAreErrorsAndUnfinishedCallsAreMuted() {
        XCTAssertEqual(exchange(nil, state: .failed).statusTone, .error)
        XCTAssertEqual(exchange(nil, state: .inFlight).statusTone, .muted)
        var failed = exchange(200)
        failed.errorDescription = "timed out"
        XCTAssertEqual(failed.statusTone, .error)
    }

    func testStatusTextMarksUnfinishedCallsWithoutCallingThemErrors() {
        XCTAssertEqual(exchange(404).statusText, "404")
        XCTAssertEqual(exchange(nil, state: .inFlight).statusText, "···")
        XCTAssertEqual(exchange(nil, state: .failed).statusText, "ERR")
    }
}
