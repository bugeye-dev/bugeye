import XCTest
@testable import Bugeye

/// The spec's matching semantics, and the `fail.error` to `URLError` table.
final class MockMatchingTests: XCTestCase {

    private func rule(_ type: MockMatchType, _ value: String, caseSensitive: Bool = false, method: String? = nil,
                      query: [MockCondition] = [], headers: [MockCondition] = [], enabled: Bool = true) -> MockRule {
        MockRule(name: "r", enabled: enabled, method: method,
                 url: .init(type: type, value: value, caseSensitive: caseSensitive),
                 query: query, headers: headers, action: .passthrough)
    }

    private let url = "https://api.example.com/v1/items/42?page=2&debug&q=red%20shoes"

    func testEachMatchType() {
        XCTAssertTrue(rule(.contains, "/v1/items").matches(method: "GET", url: url))
        XCTAssertFalse(rule(.contains, "/v2/").matches(method: "GET", url: url))
        XCTAssertTrue(rule(.exact, url).matches(method: "GET", url: url))
        XCTAssertFalse(rule(.exact, "https://api.example.com/v1/items/42").matches(method: "GET", url: url))
        XCTAssertTrue(rule(.prefix, "https://api.example.com/v1").matches(method: "GET", url: url))
        XCTAssertFalse(rule(.prefix, "api.example.com").matches(method: "GET", url: url), "prefix anchors at the start")
        XCTAssertTrue(rule(.regex, #"/items/\d+\?"#).matches(method: "GET", url: url))
        XCTAssertTrue(rule(.regex, "items").matches(method: "GET", url: url), "an unanchored find")
        XCTAssertFalse(rule(.regex, #"^/v1"#).matches(method: "GET", url: url))
    }

    func testCaseInsensitiveByDefaultAndCaseSensitiveOnRequest() {
        for type in [MockMatchType.contains, .prefix, .exact, .regex] {
            let value = type == .exact ? url.uppercased() : (type == .prefix ? "HTTPS://API" : "/V1/ITEMS")
            XCTAssertTrue(rule(type, value).matches(method: "GET", url: url), "\(type) should ignore case")
            XCTAssertFalse(rule(type, value, caseSensitive: true).matches(method: "GET", url: url), "\(type) should honour caseSensitive")
        }
    }

    func testAnEmptyValueNeverMatches() {
        for type in [MockMatchType.contains, .prefix, .exact, .regex] {
            XCTAssertFalse(rule(type, "").matches(method: "GET", url: url), "\(type)")
            XCTAssertFalse(rule(type, "").matches(method: "GET", url: ""), "\(type) even against an empty URL")
        }
    }

    func testAnInvalidRegexNeverMatches() {
        XCTAssertFalse(rule(.regex, "([unclosed").matches(method: "GET", url: "([unclosed"))
    }

    func testMethodAbsentMatchesAnyAndOtherwiseMustAgree() {
        XCTAssertTrue(rule(.contains, "items").matches(method: "DELETE", url: url))
        XCTAssertTrue(rule(.contains, "items", method: "POST").matches(method: "POST", url: url))
        XCTAssertFalse(rule(.contains, "items", method: "POST").matches(method: "GET", url: url))
    }

    func testDisabledRulesNeverMatch() {
        XCTAssertFalse(rule(.contains, "items", enabled: false).matches(method: "GET", url: url))
    }

    func testQueryConditionsAllMustHoldAndAbsentValueMeansAny() {
        func matches(_ query: [MockCondition]) -> Bool { rule(.contains, "items", query: query).matches(method: "GET", url: url) }
        XCTAssertTrue(matches([MockCondition(name: "page", value: "2")]))
        XCTAssertTrue(matches([MockCondition(name: "page")]), "any value")
        XCTAssertTrue(matches([MockCondition(name: "debug")]), "a name without a value is present")
        XCTAssertTrue(matches([MockCondition(name: "q", value: "red shoes")]), "values are percent-decoded")
        XCTAssertTrue(matches([MockCondition(name: "page", value: "2"), MockCondition(name: "debug")]))
        XCTAssertFalse(matches([MockCondition(name: "page", value: "3")]))
        XCTAssertFalse(matches([MockCondition(name: "missing")]))
        XCTAssertFalse(matches([MockCondition(name: "page", value: "2"), MockCondition(name: "missing")]), "all must hold")
    }

    func testARepeatedQueryNameIsSatisfiedByAnyOccurrence() {
        let repeated = "https://a.test/s?tag=a&tag=b"
        XCTAssertTrue(rule(.contains, "/s", query: [MockCondition(name: "tag", value: "b")]).matches(method: "GET", url: repeated))
        XCTAssertTrue(rule(.contains, "/s", query: [MockCondition(name: "tag", value: "a")]).matches(method: "GET", url: repeated))
        XCTAssertFalse(rule(.contains, "/s", query: [MockCondition(name: "tag", value: "c")]).matches(method: "GET", url: repeated))
    }

    func testQueryIgnoresTheFragment() {
        XCTAssertFalse(rule(.contains, "/s", query: [MockCondition(name: "x")]).matches(method: "GET", url: "https://a.test/s#x=1"))
    }

    func testHeaderConditionsAreCaseInsensitiveOnNameAndExactOnValue() {
        let headers = [HeaderPair(name: "x-test", value: "1"), HeaderPair(name: "Accept", value: "application/json")]
        func matches(_ conditions: [MockCondition]) -> Bool {
            rule(.contains, "items", headers: conditions).matches(method: "GET", url: url, headers: headers)
        }
        XCTAssertTrue(matches([MockCondition(name: "X-Test", value: "1")]))
        XCTAssertTrue(matches([MockCondition(name: "accept")]))
        XCTAssertFalse(matches([MockCondition(name: "X-Test", value: "2")]))
        XCTAssertFalse(matches([MockCondition(name: "X-Test", value: "1 ")]), "exactly equal")
        XCTAssertFalse(matches([MockCondition(name: "Authorization")]))
        XCTAssertFalse(matches([MockCondition(name: "X-Test", value: "1"), MockCondition(name: "Authorization")]))
    }

    func testTheFirstEnabledMatchInListOrderWins() throws {
        let book = MockBook(fileURL: makeTempDirectory().appendingPathComponent("mock-rules.json"))
        let off = MockRule(name: "disabled", enabled: false, url: .init(value: "items"), action: .passthrough)
        let first = MockRule(name: "first", url: .init(value: "items"), action: .fail(error: .timeout))
        let second = MockRule(name: "second", url: .init(value: "/v1"), action: .passthrough)
        for rule in [off, first, second] { book.upsert(rule) }
        XCTAssertEqual(book.firstMatch(method: "GET", url: url)?.name, "first")
        book.setEnabled(false, for: first.id)
        XCTAssertEqual(book.firstMatch(method: "GET", url: url)?.name, "second")
        book.setEnabled(false, for: second.id)
        XCTAssertNil(book.firstMatch(method: "GET", url: url))
        settle()
    }

    func testRulesSurviveARelaunchInOrder() {
        let url = makeTempDirectory().appendingPathComponent("mock-rules.json")
        let book = MockBook(fileURL: url)
        let ids = (1...3).map { index -> UUID in
            let rule = MockRule(name: "rule \(index)", url: .init(value: "/\(index)"),
                                action: .respond(status: 200, headers: [MockHeader(name: "Content-Type", value: "text/plain")], body: "b"))
            book.upsert(rule)
            return rule.id
        }
        settle()
        let relaunched = MockBook(fileURL: url)
        settle()
        XCTAssertEqual(relaunched.rules.map(\.id), ids)
    }

    // MARK: - fail.error table

    func testEveryFailErrorMapsToItsURLErrorCode() {
        let table: [(MockFailure, Int)] = [
            (.timeout, -1001), (.offline, -1009), (.connectionLost, -1005), (.cannotConnect, -1004),
            (.dnsFailure, -1003), (.tls, -1200), (.cancelled, -999), (.custom, -1)
        ]
        XCTAssertEqual(Set(table.map(\.0)), Set(MockFailure.allCases), "every spec error is covered")
        for (failure, code) in table {
            let error = failure.urlError(message: nil)
            XCTAssertEqual(error.errorCode, code, "\(failure)")
            XCTAssertEqual(error.code.rawValue, code)
            XCTAssertEqual((error as NSError).domain, NSURLErrorDomain)
        }
    }

    func testAMessageOverridesTheLocalizedDescription() {
        let error = MockFailure.custom.urlError(message: "Simulated boom")
        XCTAssertEqual(error.errorCode, URLError.unknown.rawValue)
        XCTAssertEqual(error.localizedDescription, "Simulated boom")
        XCTAssertEqual(MockFailure.timeout.urlError(message: "Slow").localizedDescription, "Slow")
        XCTAssertNotEqual(MockFailure.timeout.urlError(message: nil).localizedDescription, "Slow")
    }

    func testTheSpecNamesAreTheRawValues() {
        XCTAssertEqual(MockFailure.allCases.map(\.rawValue),
                       ["timeout", "offline", "connectionLost", "cannotConnect", "dnsFailure", "tls", "cancelled", "custom"])
    }

    func testRulesRoundTripThroughTheirSpecJSON() throws {
        let original = MockRule(name: "Full", method: "POST",
                                url: .init(type: .regex, value: "/a/\\d+", caseSensitive: true),
                                query: [MockCondition(name: "q", value: "1"), MockCondition(name: "debug")],
                                headers: [MockHeader2.pair("X-A", "1")],
                                action: .respond(status: 201, headers: [MockHeader(name: "Set-Cookie", value: "a=1"),
                                                                        MockHeader(name: "Set-Cookie", value: "b=2")],
                                                 body: "aGk=", bodyEncoding: .base64),
                                delayMs: 40)
        let data = try SpecJSON.makeEncoder().encode(original)
        XCTAssertEqual(try SpecJSON.makeDecoder().decode(MockRule.self, from: data), original)
    }
}

private enum MockHeader2 {
    static func pair(_ name: String, _ value: String) -> MockCondition { MockCondition(name: name, value: value) }
}
