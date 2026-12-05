import XCTest
@testable import Bugeye

final class MockRuleTests: XCTestCase {

    /// Rules are persisted in UserDefaults. A field added later must not make the rules a tester
    /// already saved fail to decode — that would silently wipe them on the next launch.
    func testRuleSavedBeforeFailureMessageExistedStillDecodes() throws {
        let saved = MockRule(name: "Old", pattern: "/config", action: .fail)
        var json = try XCTUnwrap(JSONSerialization.jsonObject(with: JSONEncoder().encode(saved)) as? [String: Any])
        json.removeValue(forKey: "failureMessage")
        let data = try JSONSerialization.data(withJSONObject: json)

        let decoded = try JSONDecoder().decode(MockRule.self, from: data)
        XCTAssertEqual(decoded.name, "Old")
        XCTAssertNil(decoded.failureMessage)
        XCTAssertEqual(decoded.outcomeSummary, "Fail")
    }

    func testFailureMessageShowsInSummary() {
        let rule = MockRule(name: "Down", pattern: "/config", action: .fail, failureMessage: "Server is down")
        XCTAssertEqual(rule.outcomeSummary, "Fail: Server is down")
    }

    func testFailureMessageIsIgnoredForOtherActions() {
        let rule = MockRule(name: "Ok", pattern: "/config",
                                    action: .mock(statusCode: 200, contentType: "application/json", body: "{}"),
                                    failureMessage: "stale")
        XCTAssertEqual(rule.outcomeSummary, "Mock 200")
    }

    func testPrettyPrintIfJSONLeavesSlashesUnescapedAndRejectsPlainText() {
        XCTAssertEqual(JsonColorizer.prettyPrintedIfJSON(#"{"u":"https://a.test/x"}"#),
                       "{\n  \"u\" : \"https://a.test/x\"\n}")
        XCTAssertNil(JsonColorizer.prettyPrintedIfJSON("<html>"))
        XCTAssertNil(JsonColorizer.prettyPrintedIfJSON("\"just a string\""))
    }
}
