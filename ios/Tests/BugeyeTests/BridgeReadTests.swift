import XCTest
@testable import Bugeye

final class BridgeReadTests: XCTestCase {
    private var api: BridgeHarness!

    override func setUp() {
        super.setUp()
        api = BridgeHarness(test: self)
        api.fill()
    }

    private func network(_ query: [String: String] = [:]) -> [[String: Any]] {
        api.items(api.call("/v1/network", query: query))
    }

    // MARK: network

    func testNetworkListIsWrappedNewestFirstWithSummaries() throws {
        let response = api.call("/v1/network")
        XCTAssertEqual(response.status, 200)
        XCTAssertEqual(api.json(response)["untrusted"] as? Bool, true)
        let rows = api.items(response)
        XCTAssertEqual(rows.count, 6)
        let times = rows.compactMap { $0["timestamp"] as? Int64 }
        XCTAssertEqual(times, times.sorted(by: >))
        let login = try XCTUnwrap(rows.first { ($0["method"] as? String) == "POST" })
        XCTAssertEqual(Set(login.keys), ["id", "method", "url", "status", "durationMs", "mocked", "timestamp"])
        let pending = try XCTUnwrap(rows.first { ($0["url"] as? String ?? "").hasSuffix("/v1/slow") })
        XCTAssertTrue(pending["status"] is NSNull, "no response yet reads null")
        XCTAssertEqual(login["status"] as? Int, 200)
        XCTAssertEqual(login["durationMs"] as? Int, 240)
        XCTAssertEqual(login["mocked"] as? Bool, false)
        XCTAssertEqual(login["url"] as? String, "https://api.example.test/v1/login?lang=en&token=••••")
        XCTAssertNotNil(UUID(uuidString: login["id"] as? String ?? ""))
    }

    func testNetworkFilters() {
        XCTAssertEqual(network(["status": "mocked"]).count, 1)
        XCTAssertEqual(network(["status": "failed"]).count, 1)
        XCTAssertEqual(network(["status": "slow"]).count, 1)
        XCTAssertEqual(network(["q": "login"]).count, 1)
        XCTAssertEqual(network(["q": "POST"]).count, 1)
        XCTAssertEqual(network(["q": "cdn.example.test"]).count, 1)
        XCTAssertEqual(network(["q": "200"]).count, 3)
        XCTAssertEqual(network(["q": "abc123"]).count, 0, "a hidden value cannot be searched for")
        XCTAssertEqual(network(["q": "nothing-matches"]).count, 0)
        XCTAssertEqual(network(["limit": "2"]).count, 2)
        XCTAssertEqual(network(["limit": "100000"]).count, 6)
    }

    func testNetworkSinceIsEpochMilliseconds() {
        let base = SpecJSON.milliseconds(ExportFixtures.base)
        XCTAssertEqual(network(["since": String(base + 3_500)]).count, 3)
        XCTAssertEqual(network(["since": String(base + 100_000)]).count, 0)
    }

    func testBadQueryValuesAreBadRequests() {
        for query in [["limit": "0"], ["limit": "x"], ["since": "x"], ["status": "bogus"]] {
            let response = api.call("/v1/network", query: query)
            XCTAssertEqual(response.status, 400, "\(query)")
            XCTAssertEqual((api.json(response)["error"] as? [String: Any])?["code"] as? String, "bad_request")
        }
    }

    func testCompletedCallMatchesTheExchangeSchema() throws {
        let rows = network()
        let id = try XCTUnwrap(rows.first { ($0["method"] as? String) == "POST" }?["id"] as? String)
        let response = api.call("/v1/network/\(id)")
        XCTAssertEqual(response.status, 200)
        let call = api.json(response)
        XCTAssertEqual(call["untrusted"] as? Bool, true)
        XCTAssertEqual(call["id"] as? String, id)
        XCTAssertEqual(call["state"] as? String, "completed")
        XCTAssertEqual(call["durationMs"] as? Int, 240)
        XCTAssertNotNil(call["startedAt"] as? Int64)
        let request = try XCTUnwrap(call["request"] as? [String: Any])
        XCTAssertEqual(request["method"] as? String, "POST")
        let requestHeaders = try XCTUnwrap(request["headers"] as? [[String: String]])
        XCTAssertEqual(requestHeaders.first { $0["name"] == "Authorization" }?["value"], "••••")
        XCTAssertEqual(requestHeaders.first { $0["name"] == "Content-Type" }?["value"], "application/json")
        let requestBody = try XCTUnwrap(request["body"] as? [String: Any])
        XCTAssertEqual(requestBody["state"] as? String, "captured")
        XCTAssertEqual(requestBody["byteCount"] as? Int, 35)
        XCTAssertEqual(requestBody["text"] as? String, #"{"user":"ann","password":"••••"}"#)
        let reply = try XCTUnwrap(call["response"] as? [String: Any])
        XCTAssertEqual(reply["status"] as? Int, 200)
        XCTAssertEqual(reply["statusText"] as? String, "OK")
        XCTAssertTrue((reply["body"] as? [String: Any])?["text"] as? String == #"{"ok":true,"refreshToken":"••••"}"#)
    }

    func testFailedInFlightMockedAndHopCalls() throws {
        func detail(_ match: (String) -> Bool) throws -> [String: Any] {
            let row = try XCTUnwrap(network().first { match($0["url"] as? String ?? "") })
            return api.json(api.call("/v1/network/\(row["id"] as! String)"))
        }
        let failed = try detail { $0.hasSuffix("/v1/feed") }
        XCTAssertEqual(failed["state"] as? String, "failed")
        XCTAssertEqual(failed["error"] as? String, "The request timed out.")
        XCTAssertEqual(failed["durationMs"] as? Int, 30_000)
        XCTAssertNil(failed["response"])

        let pending = try detail { $0.hasSuffix("/v1/slow") }
        XCTAssertEqual(pending["state"] as? String, "inFlight")
        XCTAssertNil(pending["durationMs"])
        XCTAssertNil(pending["response"])

        let mocked = try detail { $0.hasSuffix("/v1/config") }
        let mock = try XCTUnwrap(mocked["mock"] as? [String: Any])
        XCTAssertEqual(mock["ruleName"] as? String, "Empty config")
        XCTAssertEqual(mock["action"] as? String, "respond")

        let hop = try detail { $0.contains("example.test/old") }
        XCTAssertEqual(hop["redirectHop"] as? Bool, true)
        let location = ((hop["response"] as? [String: Any])?["headers"] as? [[String: String]])?
            .first { $0["name"] == "Location" }?["value"]
        XCTAssertEqual(location, "https://example.test/new?api_key=••••")
    }

    func testBinaryBodyKeepsItsSizeAndNoText() throws {
        let row = try XCTUnwrap(network().first { ($0["url"] as? String ?? "").hasSuffix("logo.png") })
        let call = api.json(api.call("/v1/network/\(row["id"] as! String)"))
        let body = try XCTUnwrap((call["response"] as? [String: Any])?["body"] as? [String: Any])
        XCTAssertEqual(body["state"] as? String, "binary")
        XCTAssertEqual(body["byteCount"] as? Int, 4)
    }

    func testABinaryBodyOver256KiBIsCutAndFlagged() throws {
        let raw = Data(repeating: 7, count: 300_000)
        let call = ExportFixtures.completed(
            ExportFixtures.exchange(url: "https://api.example.test/blob", at: 10),
            headers: ["Content-Type": "application/octet-stream"],
            body: .binary(bytes: raw.count, base64: raw.base64EncodedString(), reason: nil))
        api.stores.traffic.insert(call)
        settle()
        let body = try XCTUnwrap(
            (api.json(api.call("/v1/network/\(SpecJSON.string(call.id))"))["response"] as? [String: Any])?["body"]
                as? [String: Any])
        XCTAssertEqual(body["truncated"] as? Bool, true)
        XCTAssertEqual(body["encoding"] as? String, "base64")
        let text = try XCTUnwrap(body["text"] as? String)
        XCTAssertLessThanOrEqual(text.utf8.count, BridgeEncoding.bodyCap)
        XCTAssertNotNil(Data(base64Encoded: text), "the cut still decodes")
    }

    func testBodiesOver256KiBAreCutAndFlagged() throws {
        let text = #"{"note":""# + String(repeating: "é", count: 200_000) + #""}"#
        let call = ExportFixtures.completed(
            ExportFixtures.exchange(url: "https://api.example.test/big", at: 9),
            headers: ["Content-Type": "application/json"], body: .captured(text: text, bytes: text.utf8.count))
        api.stores.traffic.insert(call)
        settle()
        let body = try XCTUnwrap(
            (api.json(api.call("/v1/network/\(SpecJSON.string(call.id))"))["response"] as? [String: Any])?["body"]
                as? [String: Any])
        XCTAssertEqual(body["state"] as? String, "truncated")
        XCTAssertEqual(body["truncated"] as? Bool, true)
        XCTAssertLessThanOrEqual((body["text"] as? String ?? "").utf8.count, BridgeEncoding.bodyCap)
        XCTAssertGreaterThan((body["text"] as? String ?? "").utf8.count, BridgeEncoding.bodyCap - 4)
        XCTAssertEqual(body["byteCount"] as? Int, text.utf8.count)
    }

    func testUnknownCallIs404() {
        XCTAssertEqual(api.call("/v1/network/\(UUID().uuidString)").status, 404)
        XCTAssertEqual(api.call("/v1/network/not-an-id").status, 404)
    }

    // MARK: events, crashes, flags, mocks

    func testEventsAreWrappedNewestFirstAndFilterable() throws {
        let response = api.call("/v1/events")
        XCTAssertEqual(api.json(response)["untrusted"] as? Bool, true)
        let rows = api.items(response)
        XCTAssertEqual(rows.compactMap { $0["name"] as? String }, ["Tap", "checkout_started", "Home"])
        let started = try XCTUnwrap(rows.first { ($0["name"] as? String) == "checkout_started" })
        XCTAssertEqual((started["properties"] as? [String: Any])?["authToken"] as? String, "••••")
        XCTAssertNotNil(started["id"] as? String)
        XCTAssertNotNil(started["timestamp"] as? Int64)
        XCTAssertEqual(api.items(api.call("/v1/events", query: ["q": "tap"])).count, 1)
        XCTAssertEqual(api.items(api.call("/v1/events", query: ["limit": "1"])).count, 1)
        let base = SpecJSON.milliseconds(ExportFixtures.base)
        XCTAssertEqual(api.items(api.call("/v1/events", query: ["since": String(base + 1_500)])).count, 1)
    }

    func testCrashesAreSpecRecordsNewestFirst() {
        let response = api.call("/v1/crashes")
        XCTAssertEqual(api.json(response)["untrusted"] as? Bool, true)
        let rows = api.items(response)
        XCTAssertEqual(rows.compactMap { $0["kind"] as? String }, ["handledError", "breadcrumb"])
        XCTAssertEqual(rows[0]["type"] as? String, "URLError")
        XCTAssertEqual(rows[0]["message"] as? String, "offline")
        XCTAssertEqual(rows[0]["thread"] as? String, "main")
        XCTAssertEqual(api.items(api.call("/v1/crashes", query: ["limit": "1"])).count, 1)
    }

    func testCrashTextIsMasked() {
        api.stores.crashes.record(
            CrashEntry(
                kind: .handledError, type: "Decode", message: #"{"password":"crash-secret"}"#, stackTrace: nil,
                threadName: nil, timestamp: ExportFixtures.base.addingTimeInterval(50)))
        settle()
        let text = String(decoding: api.call("/v1/crashes").body, as: UTF8.self)
        XCTAssertFalse(text.contains("crash-secret"))
        XCTAssertTrue(text.contains("••••"))
    }

    func testFlagsListHasCurrentValuesAndIsMarkedUntrusted() {
        api.stores.flags.register([
            Flag(key: "new_checkout", title: "New checkout", summary: "Try it", defaultEnabled: false),
            Flag(key: "dark", title: "Dark", defaultEnabled: true, appliesWhen: "After restart")
        ])
        api.stores.flags.set("new_checkout", enabled: true)
        settle()
        let response = api.call("/v1/flags")
        XCTAssertEqual(api.json(response)["untrusted"] as? Bool, true)
        let rows = api.items(response)
        let checkout = rows.first { ($0["key"] as? String) == "new_checkout" }
        XCTAssertEqual(checkout?["enabled"] as? Bool, true)
        XCTAssertEqual(checkout?["defaultValue"] as? Bool, false)
        XCTAssertEqual(checkout?["title"] as? String, "New checkout")
        XCTAssertEqual(checkout?["description"] as? String, "Try it")
        let dark = rows.first { ($0["key"] as? String) == "dark" }
        XCTAssertEqual(dark?["enabled"] as? Bool, true)
        XCTAssertNil(dark?["note"], "only the spec's fields")
        XCTAssertEqual(Set(dark?.keys ?? [:].keys), ["key", "title", "defaultValue", "enabled"])
    }

    func testMocksAreSpecRules() {
        let response = api.call("/v1/mocks")
        XCTAssertEqual(api.json(response)["untrusted"] as? Bool, true)
        let rules = api.items(response)
        XCTAssertEqual(rules.count, 1)
        XCTAssertEqual(rules[0]["name"] as? String, "Empty config")
        XCTAssertEqual(rules[0]["enabled"] as? Bool, true)
        XCTAssertEqual(((rules[0]["action"]) as? [String: Any])?["type"] as? String, "respond")
        XCTAssertEqual(
            ((rules[0]["match"] as? [String: Any])?["url"] as? [String: Any])?["value"] as? String, "/v1/config")
    }

    // MARK: session and masking

    func testSessionIsAMaskedZipBundle() throws {
        let response = api.call("/v1/session")
        XCTAssertEqual(response.status, 200)
        XCTAssertEqual(response.contentType, "application/zip")
        let zip = try ZipReader(data: response.body)
        XCTAssertTrue(zip.names.contains("manifest.json"))
        XCTAssertTrue(zip.names.contains("network.har"))
        XCTAssertFalse(zip.names.contains("app-data.json"), "the app's own data stays on the device")
        let manifest = try jsonObject(try zip.contents(of: "manifest.json"))
        XCTAssertEqual(manifest["masked"] as? Bool, true)
        for name in zip.names {
            let text = String(decoding: try zip.contents(of: name), as: UTF8.self)
            for secret in [
                "live-secret", "hunter2", "abc123", "r-1", "ls-secret", "web-secret", "\"a-1\"", "e3b0c44298fc1c14"
            ] {
                XCTAssertFalse(text.contains(secret), "\(secret) leaked into \(name)")
            }
        }
    }

    func testSessionMasksFreeTextInCrashesAndFailedCalls() throws {
        var snapshot = ExportFixtures.snapshot()
        snapshot.crashes.append(
            CrashEntry(
                kind: .handledError, type: "Login", message: "failed: Cookie: JSESSIONID=leak-crash-1",
                stackTrace: "at Foo.bar secret=abc=leak-crash-2 now", threadName: nil,
                timestamp: ExportFixtures.base.addingTimeInterval(60), details: ["note": "token=leak-crash-3"]))
        var failed = ExportFixtures.exchange(url: "https://api.example.test/boom", at: 11)
        failed.state = .failed
        failed.errorDescription = "connection lost: password=leak-har-1 retry=2"
        snapshot.exchanges.append(failed)
        api.context.snapshot = { snapshot }
        let zip = try ZipReader(data: api.call("/v1/session").body)
        let crashes = String(decoding: try zip.contents(of: "crashes.jsonl"), as: UTF8.self)
        let har = String(decoding: try zip.contents(of: "network.har"), as: UTF8.self)
        XCTAssertTrue(crashes.contains("Foo.bar"), "the crash is in the file")
        for leak in ["leak-crash-1", "leak-crash-2", "leak-crash-3"] { XCTAssertFalse(crashes.contains(leak), leak) }
        XCTAssertTrue(har.contains("connection lost"), "the failed call is in the file")
        XCTAssertFalse(har.contains("leak-har-1"))
        XCTAssertTrue(har.contains("retry=2"), "the rest of the message stays")
    }

    func testNoSecretInAnyReadResponse() throws {
        api.stores.mocks.append([
            MockRule(
                name: "Login stub", url: .init(value: "https://api.example.test/login?token=mock-secret"),
                action: .respond(
                    status: 200, headers: [MockHeader(name: "Set-Cookie", value: "sid=mock-cookie")],
                    body: #"{"accessToken":"mock-body-secret"}"#))
        ])
        settle()
        let id = try XCTUnwrap(network().first { ($0["method"] as? String) == "POST" }?["id"] as? String)
        let paths = [
            "/v1/info", "/v1/network", "/v1/network/\(id)", "/v1/events", "/v1/crashes", "/v1/flags", "/v1/mocks"
        ]
        for path in paths {
            let text = String(decoding: api.call(path).body, as: UTF8.self)
            for secret in [
                "live-secret", "hunter2", "abc123", "refreshToken\":\"r-1", "\"t-1\"", "mock-secret", "mock-cookie",
                "mock-body-secret", api.bearer
            ] {
                XCTAssertFalse(text.contains(secret), "\(secret) leaked from \(path)")
            }
        }
    }

    func testReadsNeedOnlyTheTokenNotAnApproval() {
        XCTAssertEqual(api.call("/v1/network").status, 200)
        XCTAssertEqual(api.call("/v1/network", token: nil).status, 401)
        XCTAssertEqual(api.call("/v1/network", token: "wrong").status, 401)
        XCTAssertEqual(api.call("/v1/network", headers: ["origin": "https://x.example"]).status, 403)
    }
}

final class BridgeFreeTextTests: XCTestCase {
    func testMasksPairsAndBearerTokensInPlainText() {
        let text = "Request failed: token=abc12345 for user ann, Authorization: Bearer abcdefgh12345678, retry=3"
        let masked = BridgeFreeText.mask(text)
        XCTAssertFalse(masked.contains("abc12345"))
        XCTAssertFalse(masked.contains("abcdefgh12345678"))
        XCTAssertTrue(masked.contains("user ann"))
        XCTAssertTrue(masked.contains("retry=3"))
    }

    func testLeavesPlainTextAlone() {
        XCTAssertEqual(BridgeFreeText.mask("The request timed out."), "The request timed out.")
    }
}
