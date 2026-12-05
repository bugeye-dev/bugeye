import XCTest
@testable import Bugeye

final class MockRuleTests: XCTestCase {

    func testFailureMessageShowsInSummary() {
        let rule = MockRule(name: "Down", url: .init(value: "/config"),
                            action: .fail(error: .custom, message: "Server is down"))
        XCTAssertEqual(rule.outcomeSummary, "Fail: Server is down")
    }

    func testFailureWithoutAMessageNamesTheError() {
        let rule = MockRule(name: "Down", url: .init(value: "/config"), action: .fail(error: .timeout))
        XCTAssertEqual(rule.outcomeSummary, "Fail: Timeout")
    }

    func testRespondSummaryShowsTheStatus() {
        let rule = MockRule(name: "Ok", url: .init(value: "/config"),
                            action: .respond(status: 200, headers: [], body: "{}"))
        XCTAssertEqual(rule.outcomeSummary, "Mock 200")
    }

    func testPrettyPrintIfJSONLeavesSlashesUnescapedAndRejectsPlainText() {
        XCTAssertEqual(JsonColorizer.prettyPrintedIfJSON(#"{"u":"https://a.test/x"}"#),
                       "{\n  \"u\" : \"https://a.test/x\"\n}")
        XCTAssertNil(JsonColorizer.prettyPrintedIfJSON("<html>"))
        XCTAssertNil(JsonColorizer.prettyPrintedIfJSON("\"just a string\""))
    }
}
