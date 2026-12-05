import XCTest
import SwiftUI
@testable import Bugeye

/// "Mock this call" and the response-body editor it opens.
final class MockEditingTests: XCTestCase {

    // MARK: - Mock this call

    func testMockThisCallReplaysTheCapturedResponse() {
        var request = URLRequest(url: URL(string: "https://api.example.test/api/v1/items/upcoming?userId=9&page=2")!)
        request.httpMethod = "GET"
        var call = HttpExchange(request: request, requestBody: .absent)
        call.statusCode = 404
        call.responseHeaders = [HeaderPair(name: "content-type", value: "application/problem+json")]
        call.responseBody = .captured(text: #"{"error":"none"}"#, bytes: 16)

        let rule = MockRule.prefilled(from: call)
        XCTAssertEqual(rule.match.method, "GET")
        XCTAssertEqual(rule.match.url.value, "https://api.example.test/api/v1/items/upcoming", "query dropped so other pages still match")
        XCTAssertEqual(rule.match.url.type, .prefix)
        XCTAssertTrue(rule.enabled)
        XCTAssertEqual(rule.action, .respond(status: 404,
                                             headers: [MockHeader(name: "Content-Type", value: "application/problem+json")],
                                             body: #"{"error":"none"}"#))
        XCTAssertTrue(rule.matches(method: "GET", url: "https://api.example.test/api/v1/items/upcoming?userId=1"))
    }

    func testMockThisCallMatchesOnlyTheSameHostAndPath() {
        let call = HttpExchange(request: URLRequest(url: URL(string: "https://api.example.test/v1/items?page=1")!), requestBody: .absent)
        let rule = MockRule.prefilled(from: call)
        XCTAssertTrue(rule.matches(method: "GET", url: "https://api.example.test/v1/items?page=2"))
        XCTAssertFalse(rule.matches(method: "GET", url: "https://other.test/v1/items"))
        XCTAssertFalse(rule.matches(method: "GET", url: "https://api.example.test/v1/users"))
        XCTAssertFalse(rule.matches(method: "GET", url: "http://api.example.test/v1/items"))
        XCTAssertFalse(rule.matches(method: "POST", url: "https://api.example.test/v1/items"))
    }

    func testMockThisCallOnTheRootNeverMatchesEveryCallOnTheHost() {
        for address in ["https://api.example.test/", "https://api.example.test", "https://api.example.test/?lang=en"] {
            let call = HttpExchange(request: URLRequest(url: URL(string: address)!), requestBody: .absent)
            let rule = MockRule.prefilled(from: call)
            XCTAssertEqual(rule.match.url.type, .exact, address)
            XCTAssertEqual(rule.match.url.value, address, address)
            XCTAssertTrue(rule.matches(method: "GET", url: address), address)
            XCTAssertFalse(rule.matches(method: "GET", url: "https://api.example.test/v1/items"), address)
            XCTAssertFalse(rule.matches(method: "GET", url: "https://other.test/"), address)
        }
    }

    func testMockThisCallOnAFailedCallDefaultsToA200JSONShell() {
        var call = HttpExchange(request: URLRequest(url: URL(string: "https://x.test/a")!), requestBody: .absent)
        call.state = .failed
        let rule = MockRule.prefilled(from: call)
        XCTAssertEqual(rule.action, .respond(status: 200,
                                             headers: [MockHeader(name: "Content-Type", value: "application/json")], body: ""))
    }

    // MARK: - Colouring

    private func tokens(_ json: String) -> [String] {
        let text = json as NSString
        return CodeText.tokens(in: text).map { "\($0.token):\(text.substring(with: $0.range))" }
    }

    func testTokensDistinguishKeysFromValues() {
        XCTAssertEqual(tokens(#"{"id": 7, "name" : "a\"b", "ok": true, "x": null, "n": -1.5e3}"#), [
            #"key:"id""#, "number:7", #"key:"name""#, #"string:"a\"b""#, #"key:"ok""#, "keyword:true",
            #"key:"x""#, "keyword:null", #"key:"n""#, "number:-1.5e3"
        ])
    }

    func testAnUnterminatedStringColoursToTheEndInsteadOfHanging() {
        XCTAssertEqual(tokens(#"{"open"#), [#"string:"open"#])
    }

    func testTokenRangesAreUTF16() {
        // An emoji is two UTF-16 units; a Character-based range would be off by one after it.
        let text = #"{"😀": 1}"# as NSString
        let ranges = CodeText.tokens(in: text).map(\.range)
        XCTAssertEqual(ranges.map { text.substring(with: $0) }, [#""😀""#, "1"])
    }

    // MARK: - Find

    func testFindIsCaseInsensitiveNonOverlappingAndCapped() {
        XCTAssertEqual(CodeText.matches(of: "aa", in: "AAAA aa" as NSString).count, 3)
        XCTAssertTrue(CodeText.matches(of: "  ", in: "a  b" as NSString).isEmpty, "blank search finds nothing")
        let long = String(repeating: "x", count: 1_000) as NSString
        XCTAssertEqual(CodeText.matches(of: "x", in: long).count, CodeText.maxMatches)
    }

    // MARK: - Auto-indent

    private func newline(_ text: String, at location: Int) -> (insertion: String, caret: Int) {
        CodeText.newline(in: text as NSString, replacing: NSRange(location: location, length: 0))
    }

    func testReturnKeepsTheLineIndent() {
        let result = newline("{\n    \"a\": 1,", at: 13)
        XCTAssertEqual(result.insertion, "\n    ")
        XCTAssertEqual(result.caret, 5)
    }

    func testReturnAfterAnOpenerIndentsOneMoreLevel() {
        XCTAssertEqual(newline("  \"list\": [", at: 11).insertion, "\n    ")
    }

    func testReturnBetweenBracesOpensThemOntoThreeLines() {
        let result = newline("{}", at: 1)
        XCTAssertEqual(result.insertion, "\n  \n")
        XCTAssertEqual(result.caret, 3, "caret on the indented middle line")
    }

    /// The real text view: Return goes through the delegate, which inserts the indent itself.
    func testTheEditorAppliesAutoIndentToTheTextView() {
        var bound = "{}"
        let editor = CodeEditor(text: Binding(get: { bound }, set: { bound = $0 }))
        let coordinator = editor.makeCoordinator()
        let textView = UITextView()
        textView.delegate = coordinator
        textView.text = bound

        let handledByDelegate = !coordinator.textView(textView, shouldChangeTextIn: NSRange(location: 1, length: 0),
                                                      replacementText: "\n")
        XCTAssertTrue(handledByDelegate)
        XCTAssertEqual(textView.text, "{\n  \n}")
        XCTAssertEqual(textView.selectedRange, NSRange(location: 4, length: 0))
        XCTAssertEqual(bound, "{\n  \n}", "the edit reaches the SwiftUI binding")
    }

    func testAPlainReturnIsLeftToTheTextView() {
        var bound = "abc"
        let editor = CodeEditor(text: Binding(get: { bound }, set: { bound = $0 }))
        let coordinator = editor.makeCoordinator()
        let textView = UITextView()
        textView.text = bound
        XCTAssertTrue(coordinator.textView(textView, shouldChangeTextIn: NSRange(location: 3, length: 0), replacementText: "\n"))
    }
}
