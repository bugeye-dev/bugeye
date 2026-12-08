import XCTest
@testable import Bugeye

final class MockRegexGuardTests: XCTestCase {

    private func regexRule(_ pattern: String) -> MockRule {
        MockRule(name: "r", url: .init(type: .regex, value: pattern), action: .passthrough)
    }

    func testACatastrophicPatternIsNoMatchAndMarkedSlow() {
        let rule = regexRule("(a+)+$")
        let input = String(repeating: "a", count: 30) + "!"
        XCTAssertFalse(rule.isRegexTooSlow)
        let start = Date()
        XCTAssertFalse(rule.matches(method: "GET", url: input))
        let first = Date().timeIntervalSince(start)
        print("catastrophic first match: \(first)s")
        XCTAssertLessThan(first, 1.0)
        XCTAssertTrue(rule.isRegexTooSlow)

        // A retry spends the whole budget each time: 100 of them would take 5 s.
        let again = Date()
        for _ in 0..<100 { XCTAssertFalse(rule.matches(method: "GET", url: input)) }
        let more = Date().timeIntervalSince(again)
        print("catastrophic next 100 matches: \(more)s")
        XCTAssertLessThan(more, 1.0, "a slow rule is skipped, not retried")

        var edited = rule
        edited.match.url.value = "a+!"
        XCTAssertFalse(edited.isRegexTooSlow, "a changed pattern starts fresh")
        XCTAssertTrue(edited.matches(method: "GET", url: input))
    }

    func testNormalPatternsStillMatch() {
        let rule = regexRule(#"/items/\d+"#)
        XCTAssertTrue(rule.matches(method: "GET", url: "https://a.test/items/42"))
        XCTAssertFalse(rule.matches(method: "GET", url: "https://a.test/other"))
        XCTAssertFalse(rule.isRegexTooSlow)
    }

    func testAPatternOver1000CharactersNeverMatches() {
        let long = String(repeating: "a", count: 1_001)
        XCTAssertFalse(regexRule(long).matches(method: "GET", url: long))
        let ok = String(repeating: "a", count: 1_000)
        XCTAssertTrue(regexRule(ok).matches(method: "GET", url: ok))
    }

    func testUnknownContentIsClassifiedByTheTypedError() throws {
        func rule(action: String, matchType: String = "contains") -> Data {
            Data(
                """
                {"id":"6a1f9f0e-0000-4000-8000-0000000000b1","name":"n","match":{"url":{"type":"\(matchType)","value":"x"}},"action":\(action)}
                """.utf8)
        }
        let decoder = SpecJSON.makeDecoder()

        XCTAssertThrowsError(try decoder.decode(MockRule.self, from: rule(action: #"{"type":"teleport"}"#))) { error in
            XCTAssertEqual(error as? UnknownContentError, UnknownContentError(field: "type", value: "teleport"))
        }
        XCTAssertThrowsError(
            try decoder.decode(MockRule.self, from: rule(action: #"{"type":"passthrough"}"#, matchType: "glob"))
        ) { error in
            XCTAssertEqual(error as? UnknownContentError, UnknownContentError(field: "match.url.type", value: "glob"))
        }

        struct Wrapper: Decodable { let records: [LossyRecord<MockRule>] }
        let json = Data(
            """
            {"records":[
              {"id":"6a1f9f0e-0000-4000-8000-0000000000b1","name":"n","match":{"url":{"type":"glob","value":"x"}},"action":{"type":"passthrough"}},
              {"id":"6a1f9f0e-0000-4000-8000-0000000000b2","name":"n","match":{"url":{"type":"contains","value":"x"}},"action":{"type":"teleport"}},
              {"id":"6a1f9f0e-0000-4000-8000-0000000000b3","name":"n","match":{"url":{"type":"contains"}},"action":{"type":"passthrough"}}
            ]}
            """.utf8)
        let records = try decoder.decode(Wrapper.self, from: json).records
        XCTAssertEqual(
            records.map(\.isUnderstood), [false, false, true],
            "unknown match type and action type are not understood; a missing field is just corrupt")
        XCTAssertTrue(records.allSatisfy { $0.value == nil })
    }
}
