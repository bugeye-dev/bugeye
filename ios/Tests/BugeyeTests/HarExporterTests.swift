import XCTest
@testable import Bugeye

final class HarExporterTests: XCTestCase {

    private func har(_ calls: [HttpExchange], masked: Bool = true) throws -> [String: Any] {
        try jsonObject(HarExporter(masked: masked).data(for: calls))
    }

    private func entries(_ calls: [HttpExchange], masked: Bool = true) throws -> [[String: Any]] {
        let log = try XCTUnwrap(try har(calls, masked: masked)["log"] as? [String: Any])
        return try XCTUnwrap(log["entries"] as? [[String: Any]])
    }

    private func dict(_ value: Any?, _ key: String) -> [String: Any] {
        (value as? [String: Any])?[key] as? [String: Any] ?? [:]
    }

    func testEveryRequiredHarFieldIsPresent() throws {
        let log = try XCTUnwrap(try har(ExportFixtures.snapshot().exchanges)["log"] as? [String: Any])
        XCTAssertEqual(log["version"] as? String, "1.2")
        XCTAssertEqual(dict(log, "creator")["name"] as? String, "Bugeye")
        XCTAssertEqual(dict(log, "creator")["version"] as? String, Bugeye.version)
        for entry in try XCTUnwrap(log["entries"] as? [[String: Any]]) {
            let url = (entry["request"] as? [String: Any])?["url"] as? String ?? "?"
            XCTAssertNotNil(entry["startedDateTime"] as? String, url)
            XCTAssertNotNil(entry["time"] as? Int, url)
            XCTAssertNotNil(entry["cache"] as? [String: Any], url)
            for key in ["method", "url", "httpVersion", "cookies", "headers", "queryString", "headersSize", "bodySize"]
            {
                XCTAssertNotNil(dict(entry, "request")[key], "request.\(key) of \(url)")
            }
            for key in [
                "status", "statusText", "httpVersion", "cookies", "headers", "content", "redirectURL", "headersSize",
                "bodySize"
            ] {
                XCTAssertNotNil(dict(entry, "response")[key], "response.\(key) of \(url)")
            }
            for key in ["size", "mimeType"] {
                XCTAssertNotNil(dict(dict(entry, "response"), "content")[key], "response.content.\(key) of \(url)")
            }
            for key in ["send", "wait", "receive"] {
                XCTAssertNotNil(dict(entry, "timings")[key], "timings.\(key) of \(url)")
            }
            XCTAssertNotNil(entry["_bugeye"] as? [String: Any], url)
        }
    }

    func testStatusTextIsTheReceivedPhraseElseTheStandardOne() throws {
        func text(_ code: Int, _ phrase: String?) throws -> String? {
            var call = ExportFixtures.completed(ExportFixtures.exchange(url: "https://a.test/\(code)"), status: code)
            call.reasonPhrase = phrase
            return (try entries([call]).first?["response"] as? [String: Any])?["statusText"] as? String
        }
        XCTAssertEqual(try text(200, "Teapot"), "Teapot")
        XCTAssertEqual(try text(404, nil), "Not Found")
        XCTAssertEqual(try text(404, ""), "Not Found")
    }

    func testStartedDateTimeIsIsoUtcWithMilliseconds() throws {
        let call = ExportFixtures.exchange(url: "https://a.test/", at: 0.5)
        let stamp = try XCTUnwrap(try entries([call]).first?["startedDateTime"] as? String)
        XCTAssertEqual(stamp, HarExporter.timestamp(ExportFixtures.base.addingTimeInterval(0.5)))
        XCTAssertNotNil(stamp.range(of: #"^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d\.500Z$"#, options: .regularExpression), stamp)
    }

    func testEntriesAreOrderedByStartTime() throws {
        let calls = [
            ExportFixtures.exchange(url: "https://a.test/3", at: 3),
            ExportFixtures.exchange(url: "https://a.test/1", at: 1),
            ExportFixtures.exchange(url: "https://a.test/2", at: 2)
        ]
        let urls = try entries(calls).map { dict($0, "request")["url"] as? String }
        XCTAssertEqual(urls, ["https://a.test/1", "https://a.test/2", "https://a.test/3"])
    }

    func testTimingsSumToTimeForACompletedCall() throws {
        let call = ExportFixtures.completed(ExportFixtures.exchange(url: "https://a.test/"), ms: 120)
        let entry = try XCTUnwrap(try entries([call]).first)
        let timings = try XCTUnwrap(entry["timings"] as? [String: Int])
        XCTAssertEqual(entry["time"] as? Int, 120)
        XCTAssertEqual(timings.values.filter { $0 >= 0 }.reduce(0, +), 120)
        XCTAssertEqual([timings["send"], timings["wait"], timings["receive"]], [0, 120, 0])
        XCTAssertEqual([timings["blocked"], timings["dns"], timings["connect"], timings["ssl"]], [-1, -1, -1, -1])
    }

    func testAnInFlightCallHasZeroTimeAndNoResponse() throws {
        let entry = try XCTUnwrap(try entries([ExportFixtures.exchange(url: "https://a.test/slow")]).first)
        XCTAssertEqual(entry["time"] as? Int, 0)
        let timings = try XCTUnwrap(entry["timings"] as? [String: Int])
        XCTAssertEqual([timings["send"], timings["wait"], timings["receive"]], [0, 0, 0])
        XCTAssertEqual(dict(entry, "response")["status"] as? Int, 0)
        XCTAssertEqual(dict(entry, "_bugeye")["state"] as? String, "inFlight")
        XCTAssertEqual(dict(dict(entry, "_bugeye"), "responseBodyState")["state"] as? String, "absent")
    }

    func testAFailedCallHasStatusZeroAndTheError() throws {
        var call = ExportFixtures.exchange(url: "https://a.test/feed")
        call.state = .failed
        call.errorDescription = "The request timed out."
        call.durationMs = 30_000
        let entry = try XCTUnwrap(try entries([call]).first)
        XCTAssertEqual(dict(entry, "response")["status"] as? Int, 0)
        XCTAssertEqual(dict(entry, "response")["_error"] as? String, "The request timed out.")
        XCTAssertEqual(entry["time"] as? Int, 30_000)
    }

    func testMaskedExportHidesSecretsInHeadersUrlBodiesAndCookies() throws {
        let call = try XCTUnwrap(ExportFixtures.snapshot().exchanges.last)  // the login call
        let data = try HarExporter().data(for: [call])
        let text = String(decoding: data, as: UTF8.self)
        for secret in ["live-secret", "abc123", "hunter2", "r-1", "s1", "s2"] {
            XCTAssertFalse(text.contains(secret), "\(secret) leaked")
        }
        let entry = try XCTUnwrap(try entries([call]).first)
        let request = dict(entry, "request")
        XCTAssertEqual(request["url"] as? String, "https://api.example.test/v1/login?lang=en&token=••••")
        let headers = try XCTUnwrap(request["headers"] as? [[String: String]])
        XCTAssertEqual(headers.first { $0["name"] == "Authorization" }?["value"], "••••")
        XCTAssertEqual(headers.first { $0["name"] == "Content-Type" }?["value"], "application/json")
        XCTAssertEqual(dict(request, "postData")["text"] as? String, #"{"user":"ann","password":"••••"}"#)
        let cookies = try XCTUnwrap(request["cookies"] as? [[String: String]])
        XCTAssertEqual(cookies.map { $0["name"] }, ["sid", "theme"])
        XCTAssertEqual(Set(cookies.compactMap { $0["value"] }), ["••••"])
        let content = dict(dict(entry, "response"), "content")
        XCTAssertEqual(content["text"] as? String, #"{"ok":true,"refreshToken":"••••"}"#)
    }

    func testUnmaskedExportKeepsEverything() throws {
        let call = try XCTUnwrap(ExportFixtures.snapshot().exchanges.last)
        let entry = try XCTUnwrap(try entries([call], masked: false).first)
        let request = dict(entry, "request")
        XCTAssertEqual(request["url"] as? String, "https://api.example.test/v1/login?lang=en&token=abc123")
        let headers = try XCTUnwrap(request["headers"] as? [[String: String]])
        XCTAssertEqual(headers.first { $0["name"] == "Authorization" }?["value"], "Bearer live-secret")
        XCTAssertEqual(dict(request, "postData")["text"] as? String, #"{"user":"ann","password":"hunter2"}"#)
        let cookies = try XCTUnwrap(request["cookies"] as? [[String: String]])
        XCTAssertEqual(cookies.compactMap { $0["value"] }, ["s1", "dark"])
    }

    func testABinaryBodyIsBase64EncodedWhenCaptured() throws {
        let call = ExportFixtures.completed(
            ExportFixtures.exchange(
                "POST", url: "https://a.test/up", headers: ["Content-Type": "application/octet-stream"],
                body: .binary(bytes: 3, base64: "AAEC")),
            headers: ["Content-Type": "image/png"], body: .binary(bytes: 4, base64: "iVBORw=="))
        let entry = try XCTUnwrap(try entries([call]).first)
        let post = dict(dict(entry, "request"), "postData")
        XCTAssertEqual(post["text"] as? String, "AAEC")
        XCTAssertEqual(post["_encoding"] as? String, "base64")
        let content = dict(dict(entry, "response"), "content")
        XCTAssertEqual(content["encoding"] as? String, "base64")
        XCTAssertEqual(content["text"] as? String, "iVBORw==")
        XCTAssertEqual(content["size"] as? Int, 4)
        XCTAssertEqual(content["mimeType"] as? String, "image/png")
        XCTAssertEqual(dict(dict(entry, "_bugeye"), "responseBodyState")["state"] as? String, "binary")
    }

    private func b64(_ text: String) -> String { Data(text.utf8).base64EncodedString() }

    func testMaskedExportMasksUtf8InsideABinaryBodyAndWritesItBackAsBase64() throws {
        let json = #"{"user":"ann","password":"hunter2"}"#
        let call = ExportFixtures.completed(
            ExportFixtures.exchange(
                "POST", url: "https://a.test/up", headers: ["Content-Type": "application/octet-stream"],
                body: .binary(bytes: json.utf8.count, base64: b64(json))),
            headers: ["Content-Type": "application/octet-stream"],
            body: .binary(bytes: json.utf8.count, base64: b64(json)))
        let entry = try XCTUnwrap(try entries([call]).first)
        let post = dict(dict(entry, "request"), "postData")
        XCTAssertEqual(post["_encoding"] as? String, "base64")
        let postText = try XCTUnwrap(Data(base64Encoded: try XCTUnwrap(post["text"] as? String)))
        let masked = try XCTUnwrap(try JSONSerialization.jsonObject(with: postText) as? [String: String])
        XCTAssertEqual(masked, ["user": "ann", "password": "••••"])
        let content = dict(dict(entry, "response"), "content")
        XCTAssertEqual(content["encoding"] as? String, "base64")
        let contentText = try XCTUnwrap(Data(base64Encoded: try XCTUnwrap(content["text"] as? String)))
        XCTAssertFalse(String(decoding: contentText, as: UTF8.self).contains("hunter2"))
        let raw = try XCTUnwrap(try entries([call], masked: false).first)
        XCTAssertEqual(dict(dict(raw, "response"), "content")["text"] as? String, b64(json))
    }

    func testMaskedExportLeavesNonUtf8BinaryBytesAlone() throws {
        let png = Data([0x89, 0x50, 0x4E, 0x47, 0xFF, 0x00]).base64EncodedString()
        let call = ExportFixtures.completed(
            ExportFixtures.exchange(url: "https://a.test/i.png"),
            headers: ["Content-Type": "image/png"], body: .binary(bytes: 6, base64: png))
        let content = dict(dict(try XCTUnwrap(try entries([call]).first), "response"), "content")
        XCTAssertEqual(content["text"] as? String, png)
    }

    func testMaskedExportWritesAnEncodedBodyAsSizeOnly() throws {
        let call = ExportFixtures.completed(
            ExportFixtures.exchange(
                "POST", url: "https://a.test/z", body: .binary(bytes: 6, base64: "KLUv/QEC", reason: "encoded: zstd")),
            headers: ["Content-Type": "application/json", "Content-Encoding": "zstd"],
            body: .binary(bytes: 6, base64: "KLUv/QEC", reason: "encoded: zstd"))
        let entry = try XCTUnwrap(try entries([call]).first)
        let content = dict(dict(entry, "response"), "content")
        XCTAssertNil(content["text"])
        XCTAssertNil(content["encoding"])
        XCTAssertEqual(content["size"] as? Int, 6)
        XCTAssertNil(dict(entry, "request")["postData"])
        let state = dict(dict(entry, "_bugeye"), "responseBodyState")
        XCTAssertEqual(state["state"] as? String, "binary")
        XCTAssertEqual(state["reason"] as? String, "encoded: zstd")
        let raw = try XCTUnwrap(try entries([call], masked: false).first)
        XCTAssertEqual(dict(dict(raw, "response"), "content")["text"] as? String, "KLUv/QEC")
    }

    func testABodyThatWasNotCapturedKeepsItsSizeButHasNoText() throws {
        let call = ExportFixtures.completed(
            ExportFixtures.exchange("POST", url: "https://a.test/big", body: .tooLarge(bytes: 2_000_000)),
            body: .tooLarge(bytes: 5_000_000))
        let entry = try XCTUnwrap(try entries([call]).first)
        let request = dict(entry, "request")
        XCTAssertNil(request["postData"])
        XCTAssertEqual(request["bodySize"] as? Int, 2_000_000)
        let content = dict(dict(entry, "response"), "content")
        XCTAssertNil(content["text"])
        XCTAssertNil(content["encoding"])
        XCTAssertEqual(content["size"] as? Int, 5_000_000)
        XCTAssertEqual(content["mimeType"] as? String, "x-unknown")
        let state = dict(dict(entry, "_bugeye"), "responseBodyState")
        XCTAssertEqual(state["state"] as? String, "tooLarge")
        XCTAssertEqual(state["byteCount"] as? Int, 5_000_000)
        XCTAssertNil(state["text"])
    }

    func testNotReadableBodyKeepsItsReason() throws {
        let call = ExportFixtures.completed(
            ExportFixtures.exchange(url: "https://a.test/"),
            body: .notReadable(reason: "stream"))
        let state = dict(dict(try XCTUnwrap(try entries([call]).first), "_bugeye"), "responseBodyState")
        XCTAssertEqual(state["state"] as? String, "notReadable")
        XCTAssertEqual(state["reason"] as? String, "stream")
    }

    func testDuplicateHeadersKeepTheirOrderAndRepeats() throws {
        var call = ExportFixtures.completed(ExportFixtures.exchange(url: "https://a.test/"))
        call.requestHeaders = [
            HeaderPair(name: "Accept", value: "a"), HeaderPair(name: "X-Tag", value: "1"),
            HeaderPair(name: "X-Tag", value: "2")
        ]
        call.responseHeaders = [
            HeaderPair(name: "Set-Cookie", value: "a=1; Path=/"),
            HeaderPair(name: "Content-Type", value: "text/plain"),
            HeaderPair(name: "Set-Cookie", value: "b=2; Domain=a.test; Secure")
        ]
        let entry = try XCTUnwrap(try entries([call], masked: false).first)
        let request = try XCTUnwrap(dict(entry, "request")["headers"] as? [[String: String]])
        XCTAssertEqual(request.map { "\($0["name"]!)=\($0["value"]!)" }, ["Accept=a", "X-Tag=1", "X-Tag=2"])
        let response = try XCTUnwrap(dict(entry, "response")["headers"] as? [[String: String]])
        XCTAssertEqual(response.map { $0["name"]! }, ["Set-Cookie", "Content-Type", "Set-Cookie"])
        let cookies = try XCTUnwrap(dict(entry, "response")["cookies"] as? [[String: Any]])
        XCTAssertEqual(cookies.map { $0["name"] as? String }, ["a", "b"])
        XCTAssertEqual(cookies[0]["path"] as? String, "/")
        XCTAssertEqual(cookies[1]["domain"] as? String, "a.test")
        XCTAssertEqual(cookies[1]["secure"] as? Bool, true)
    }

    func testFoldedSetCookieHeadersAreSplitWithoutBreakingExpires() throws {
        var call = ExportFixtures.completed(ExportFixtures.exchange(url: "https://a.test/"))
        call.responseHeaders = HeaderPair.pairs(fromResponseFields: [
            "Set-Cookie": "a=1; Expires=Wed, 21 Oct 2026 07:28:00 GMT; HttpOnly, b=2; Path=/x"
        ])
        XCTAssertEqual(call.responseHeaders.count, 2)
        let cookies = try XCTUnwrap(
            dict(try XCTUnwrap(try entries([call], masked: false).first), "response")["cookies"] as? [[String: Any]])
        XCTAssertEqual(cookies.map { $0["name"] as? String }, ["a", "b"])
        XCTAssertEqual(cookies[0]["httpOnly"] as? Bool, true)
        XCTAssertEqual(cookies[0]["expires"] as? String, "2026-10-21T07:28:00.000Z")
        XCTAssertEqual(cookies[1]["path"] as? String, "/x")
    }

    func testQueryStringIsParsedFromTheUrlInOrderAndDecoded() throws {
        let call = ExportFixtures.exchange(url: "https://a.test/s?q=a%20b&tag=x&tag=y&flag&empty=#frag=1")
        let query = try XCTUnwrap(
            dict(try XCTUnwrap(try entries([call]).first), "request")["queryString"] as? [[String: String]])
        XCTAssertEqual(query.map { "\($0["name"]!)=\($0["value"]!)" }, ["q=a b", "tag=x", "tag=y", "flag=", "empty="])
        let none = try XCTUnwrap(
            dict(try XCTUnwrap(try entries([ExportFixtures.exchange(url: "https://a.test/")]).first), "request")[
                "queryString"] as? [Any])
        XCTAssertTrue(none.isEmpty)
    }

    func testBugeyeObjectCarriesIdStateMockAndRedirect() throws {
        let all = try entries(ExportFixtures.snapshot().exchanges)
        let byUrl = Dictionary(
            uniqueKeysWithValues: all.map { (dict($0, "request")["url"] as! String, dict($0, "_bugeye")) })

        let mocked = try XCTUnwrap(byUrl["https://api.example.test/v1/config"])
        XCTAssertEqual(mocked["state"] as? String, "completed")
        XCTAssertEqual(dict(mocked, "mock")["ruleName"] as? String, "Empty config")
        XCTAssertEqual(dict(mocked, "mock")["action"] as? String, "respond")
        XCTAssertEqual(dict(mocked, "mock")["delayMs"] as? Int, 0)
        XCTAssertNotNil(dict(mocked, "mock")["ruleId"] as? String)
        XCTAssertNil(mocked["redirectHop"])

        let hop = try XCTUnwrap(byUrl["http://example.test/old"])
        XCTAssertEqual(hop["redirectHop"] as? Bool, true)
        XCTAssertNil(hop["mock"])

        let failed = try XCTUnwrap(byUrl["https://api.example.test/v1/feed"])
        XCTAssertEqual(failed["state"] as? String, "failed")
        let id = try XCTUnwrap(failed["id"] as? String)
        XCTAssertEqual(id, id.lowercased())
        XCTAssertNotNil(UUID(uuidString: id))
        XCTAssertEqual(dict(failed, "requestBodyState")["state"] as? String, "absent")
    }

    func testMockActionIsReadFromTheOutcome() throws {
        var delayed = ExportFixtures.completed(ExportFixtures.exchange(url: "https://a.test/d"))
        delayed.mockRuleName = "Slow"
        delayed.mockReachedNetwork = true
        delayed.injectedLatencyMs = 800
        var failing = ExportFixtures.exchange(url: "https://a.test/f")
        failing.mockRuleName = "Down"
        failing.state = .failed
        failing.durationMs = 1
        let mocks = try entries([delayed, failing]).map { dict(dict($0, "_bugeye"), "mock") }
        let byName = Dictionary(uniqueKeysWithValues: mocks.map { ($0["ruleName"] as! String, $0) })
        XCTAssertEqual(byName["Slow"]?["action"] as? String, "passthrough")
        XCTAssertEqual(byName["Slow"]?["delayMs"] as? Int, 800)
        XCTAssertEqual(byName["Down"]?["action"] as? String, "fail")
    }
}
