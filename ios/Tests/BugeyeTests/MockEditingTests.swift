import XCTest
import SwiftUI
@testable import Bugeye

final class MockEditingTests: XCTestCase {

    func testMockThisCallReplaysTheCapturedResponse() {
        var request = URLRequest(url: URL(string: "https://api.example.test/api/v1/items/upcoming?userId=9&page=2")!)
        request.httpMethod = "GET"
        var call = HttpExchange(request: request, requestBody: .absent)
        call.statusCode = 404
        call.responseHeaders = [HeaderPair(name: "content-type", value: "application/problem+json")]
        call.responseBody = .captured(text: #"{"error":"none"}"#, bytes: 16)

        let rule = MockRule.prefilled(from: call)
        XCTAssertEqual(rule.match.method, "GET")
        XCTAssertEqual(
            rule.match.url.value, "https://api.example.test/api/v1/items/upcoming",
            "query dropped so other pages still match")
        XCTAssertEqual(rule.match.url.type, .prefix)
        XCTAssertTrue(rule.enabled)
        XCTAssertEqual(
            rule.action,
            .respond(
                status: 404,
                headers: [MockHeader(name: "content-type", value: "application/problem+json")],
                body: #"{"error":"none"}"#))
        XCTAssertTrue(rule.matches(method: "GET", url: "https://api.example.test/api/v1/items/upcoming?userId=1"))
    }

    func testMockThisCallMatchesOnlyTheSameHostAndPath() {
        let call = HttpExchange(
            request: URLRequest(url: URL(string: "https://api.example.test/v1/items?page=1")!), requestBody: .absent)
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
        XCTAssertEqual(
            rule.action,
            .respond(
                status: 200,
                headers: [MockHeader(name: "Content-Type", value: "application/json")], body: ""))
    }

    private func call(_ configure: (inout HttpExchange) -> Void) -> HttpExchange {
        var call = HttpExchange(request: URLRequest(url: URL(string: "https://x.test/a")!), requestBody: .absent)
        call.statusCode = 200
        configure(&call)
        return call
    }

    func testMockThisCallKeepsEveryHeaderExceptUnsafeOnes() {
        let rule = MockRule.prefilled(
            from: call {
                $0.responseHeaders = [
                    HeaderPair(name: "Content-Type", value: "text/plain"),
                    HeaderPair(name: "Content-Length", value: "9"),
                    HeaderPair(name: "Set-Cookie", value: "a=1"),
                    HeaderPair(name: "Transfer-Encoding", value: "chunked"),
                    HeaderPair(name: "Set-Cookie", value: "b=2"),
                    HeaderPair(name: "Content-Encoding", value: "gzip"),
                    HeaderPair(name: "Connection", value: "keep-alive"),
                    HeaderPair(name: "Keep-Alive", value: "timeout=5"),
                    HeaderPair(name: "ETag", value: "x")
                ]
                $0.durationMs = 900
            })
        guard case .respond(_, let headers, _, _) = rule.action else { return XCTFail("expected a response") }
        XCTAssertEqual(
            headers.map { "\($0.name)=\($0.value)" },
            ["Content-Type=text/plain", "Set-Cookie=a=1", "Set-Cookie=b=2", "ETag=x"])
        XCTAssertEqual(rule.delayMs, 0)
        XCTAssertTrue(rule.match.query.isEmpty && rule.match.headers.isEmpty)
    }

    func testMockThisCallOnABinaryBodyUsesBase64() {
        let rule = MockRule.prefilled(from: call { $0.responseBody = .binary(bytes: 3, base64: "AAEC") })
        XCTAssertEqual(
            rule.action,
            .respond(
                status: 200, headers: [MockHeader(name: "Content-Type", value: "application/json")], body: "AAEC",
                bodyEncoding: .base64))
    }

    func testMockThisCallOnATooLargeBodyLeavesItEmptyAndSaysSo() {
        let big = call { $0.responseBody = .tooLarge(bytes: 3 * 1024 * 1024) }
        guard case .respond(_, _, let body, _) = MockRule.prefilled(from: big).action else { return XCTFail() }
        XCTAssertEqual(body, "")
        XCTAssertEqual(MockRule.prefillNote(for: big), "Body was too large to capture (3072 KB)")
        XCTAssertNil(MockRule.prefillNote(for: call { $0.responseBody = .captured(text: "{}", bytes: 2) }))
    }

    func testMockThisCallOnAFailedCallBecomesAFailure() {
        let timedOut = call {
            $0.statusCode = nil
            $0.state = .failed
            $0.errorDescription = "The request timed out."
        }
        let rule = MockRule.prefilled(from: timedOut)
        XCTAssertEqual(rule.action, .fail(error: .timeout, message: "The request timed out."))
        XCTAssertEqual(MockFailure(describing: "The Internet connection appears to be offline."), .offline)
        XCTAssertEqual(MockFailure(describing: "A server with the specified hostname could not be found."), .dnsFailure)
        XCTAssertEqual(MockFailure(describing: "Could not connect to the server."), .cannotConnect)
        XCTAssertEqual(MockFailure(describing: "something odd"), .connectionLost)
    }

    private func tokens(_ json: String) -> [String] {
        let text = json as NSString
        return CodeStyle.tokens(in: json).map { "\($0.token):\(text.substring(with: $0.range))" }
    }

    func testTokensDistinguishKeysFromValues() {
        XCTAssertEqual(
            tokens(#"{"id": 7, "name" : "a\"b", "ok": true, "x": null, "n": -1.5e3}"#),
            [
                #"key:"id""#, "number:7", #"key:"name""#, #"string:"a\"b""#, #"key:"ok""#, "literal:true",
                #"key:"x""#, "literal:null", #"key:"n""#, "number:-1.5e3"
            ])
    }

    func testAnUnterminatedStringColoursToTheEndOfItsLine() {
        XCTAssertEqual(tokens("{\"open\n\"k\": 1}"), [#"string:"open"#, #"key:"k""#, "number:1"])
    }

    func testTokenRangesAreUTF16() {
        // An emoji is two UTF-16 units, so a Character-based range is off by one after it.
        let text = #"{"😀": 1}"#
        XCTAssertEqual(tokens(text), [#"key:"😀""#, "number:1"])
    }

    @MainActor func testRestyleColoursTokensAndHangsWrappedLines() {
        let metrics = JsonMetrics.at(13)
        let storage = NSTextStorage(string: "{\n    \"deep\": true\n}")
        CodeStyle.restyle(storage, around: NSRange(location: 0, length: storage.length), metrics: metrics)
        let key = (storage.string as NSString).range(of: "\"deep\"")
        XCTAssertEqual(
            storage.attribute(.foregroundColor, at: key.location, effectiveRange: nil) as? UIColor,
            UIColor(BugeyeTheme.codeKey))
        let style = storage.attribute(.paragraphStyle, at: key.location, effectiveRange: nil) as? NSParagraphStyle
        XCTAssertEqual(style?.headIndent ?? 0, metrics.advance * 4, accuracy: 0.01)
        XCTAssertEqual(storage.attribute(.font, at: 0, effectiveRange: nil) as? UIFont, metrics.uiFont)
    }

    @MainActor func testPastedJSONIsFormattedAtTheLinesIndent() {
        var bound = "{\n  \"a\": "
        let editor = CodeEditor(text: Binding(get: { bound }, set: { bound = $0 }))
        let coordinator = editor.makeCoordinator()
        let textView = UITextView()
        textView.delegate = coordinator
        textView.text = bound
        let end = (bound as NSString).length
        XCTAssertFalse(
            coordinator.textView(
                textView, shouldChangeTextIn: NSRange(location: end, length: 0), replacementText: #"{"b":[1,2]}"#))
        RunLoop.main.run(until: Date().addingTimeInterval(0.05))
        XCTAssertEqual(bound, "{\n  \"a\": {\n    \"b\": [\n      1,\n      2\n    ]\n  }")
        XCTAssertEqual(textView.selectedRange.location, (bound as NSString).length)
        XCTAssertTrue(
            coordinator.textView(textView, shouldChangeTextIn: NSRange(location: 0, length: 0), replacementText: "{"))
        XCTAssertTrue(
            coordinator.textView(
                textView, shouldChangeTextIn: NSRange(location: 0, length: 0), replacementText: "<b>hi</b>"))
        XCTAssertTrue(
            coordinator.textView(
                textView, shouldChangeTextIn: NSRange(location: 0, length: 0), replacementText: "{not json"))
    }

    func testTheStatusLineSaysWhatIsWrong() {
        XCTAssertNil(BodyCheck.status(of: "  \n"))
        XCTAssertEqual(BodyCheck.status(of: "<html>"), "Not JSON")
        XCTAssertEqual(BodyCheck.status(of: #"{"a": [1, 2]}"#), "Valid JSON")
        XCTAssertEqual(
            BodyCheck.status(of: "{\n  \"a\": 1,\n  \"b\": [1, 2] \"c\"\n}"),
            "Error at line 3, column 15: expected ','")
    }

    @MainActor func testColouringALargePasteStaysQuick() {
        let item = #"{"id": 12, "name": "Canvas tote", "tags": ["sale", "new"], "ok": true, "note": null},"#
        let text = JsonFormatter.formattedText("[" + String(repeating: item, count: 2_400) + "1]")!
        XCTAssertGreaterThan(text.utf8.count, 200_000)
        let metrics = JsonMetrics.at(13)
        measure {
            let storage = NSTextStorage(string: text)
            CodeStyle.restyle(storage, around: NSRange(location: 0, length: storage.length), metrics: metrics)
        }
    }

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

    func testTheEditorAppliesAutoIndentToTheTextView() {
        var bound = "{}"
        let editor = CodeEditor(text: Binding(get: { bound }, set: { bound = $0 }))
        let coordinator = editor.makeCoordinator()
        let textView = UITextView()
        textView.delegate = coordinator
        textView.text = bound

        let handledByDelegate = !coordinator.textView(
            textView, shouldChangeTextIn: NSRange(location: 1, length: 0),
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
        XCTAssertTrue(
            coordinator.textView(textView, shouldChangeTextIn: NSRange(location: 3, length: 0), replacementText: "\n"))
    }
}
