import XCTest
@testable import Bugeye

/// Masked mock rules, per-export folders, event copy, matcher details and import limits.
final class ExportHardeningTests: XCTestCase {

    private func tokenRule(enabled: Bool = true) -> MockRule {
        MockRule(name: "Login", enabled: enabled, method: "POST", url: .init(value: "/login"),
                 headers: [MockCondition(name: "Authorization", value: "Bearer abc"), MockCondition(name: "X-Trace", value: "t1")],
                 action: .respond(status: 200,
                                  headers: [MockHeader(name: "Content-Type", value: "application/json"),
                                            MockHeader(name: "Set-Cookie", value: "sid=zzz")],
                                  body: #"{"token":"eyJsecret","user":"ann"}"#))
    }

    private func respondParts(_ rule: MockRule) throws -> (headers: [MockHeader], body: String, encoding: MockBodyEncoding) {
        guard case .respond(_, let headers, let body, let encoding) = rule.action else {
            XCTFail("not a respond rule")
            throw CocoaError(.fileReadUnknown)
        }
        return (headers, body, encoding)
    }

    // MARK: Masked exports hide body tokens and sensitive header values

    func testMaskedRuleHidesTheBodyTokenAndSensitiveHeaderValues() throws {
        let original = tokenRule()
        let masked = original.masked()
        let parts = try respondParts(masked)
        XCTAssertFalse(parts.body.contains("eyJsecret"))
        XCTAssertTrue(parts.body.contains(Redactor.mask))
        XCTAssertTrue(parts.body.contains("ann"), "other values stay")
        XCTAssertEqual(parts.headers.map(\.value), ["application/json", Redactor.mask])
        XCTAssertEqual(masked.match.headers.map { $0.value }, [Redactor.mask, "t1"])
        XCTAssertEqual(masked.id, original.id)
        XCTAssertTrue(try respondParts(original).body.contains("eyJsecret"), "the rule on the device is a value copy, untouched")
    }

    func testMaskedRuleHidesQueryConditionsURLsAndURLValuedHeaders() throws {
        let rule = MockRule(name: "Callback", url: .init(type: .exact, value: "https://api.example.com/cb?access_token=abc&page=2"),
                            query: [MockCondition(name: "code", value: "c1"), MockCondition(name: "otp", value: "123456")],
                            action: .respond(status: 302,
                                             headers: [MockHeader(name: "Location", value: "https://app.example.com/#id_token=xyz&state=s")],
                                             body: ""))
        let masked = rule.masked()
        XCTAssertEqual(masked.match.url.value, "https://api.example.com/cb?access_token=\(Redactor.mask)&page=2")
        XCTAssertEqual(masked.match.query.map { $0.value }, ["c1", Redactor.mask])
        let parts = try respondParts(masked)
        XCTAssertEqual(parts.headers.first?.value, "https://app.example.com/#id_token=\(Redactor.mask)&state=s")
        let pattern = MockRule(name: "Pattern", url: .init(value: "/login?token=abc"), action: .passthrough)
        XCTAssertEqual(pattern.masked().match.url.value, "/login?token=abc", "only absolute URLs go through the URL rule")
    }

    func testMaskedBase64BodyThatHoldsTextIsMaskedAndStaysBase64() throws {
        let encoded = Data(#"{"access_token":"zzz9"}"#.utf8).base64EncodedString()
        let rule = MockRule(name: "b", url: .init(value: "/b"),
                            action: .respond(status: 200, headers: [MockHeader(name: "Content-Type", value: "application/json")],
                                             body: encoded, bodyEncoding: .base64))
        let parts = try respondParts(rule.masked())
        XCTAssertEqual(parts.encoding, .base64)
        let text = String(decoding: try XCTUnwrap(Data(base64Encoded: parts.body)), as: UTF8.self)
        XCTAssertFalse(text.contains("zzz9"))
        XCTAssertTrue(text.contains(Redactor.mask))
        // Bytes that are not text have nothing to mask.
        let binary = MockRule(name: "p", url: .init(value: "/p"),
                              action: .respond(status: 200, headers: [], body: Data([0xFF, 0xFE, 0x00]).base64EncodedString(), bodyEncoding: .base64))
        XCTAssertEqual(binary.masked(), binary)
    }

    func testMaskedSessionBundleMasksRulesAndUnmaskedKeepsThem() throws {
        var snapshot = SessionSnapshot()
        snapshot.mockRules = [tokenRule()]
        let exporter = SessionExporter(clock: { ExportFixtures.base }, outputDirectory: makeTempDirectory())
        let masked = try exporter.documents(for: snapshot, masked: true)
        let text = String(decoding: try XCTUnwrap(masked["mock-rules.json"]), as: UTF8.self)
        XCTAssertFalse(text.contains("eyJsecret"))
        XCTAssertFalse(text.contains("Bearer abc"))
        XCTAssertFalse(text.contains("sid=zzz"))
        XCTAssertTrue(text.contains(Redactor.mask))
        let open = String(decoding: try XCTUnwrap(try exporter.documents(for: snapshot, masked: false)["mock-rules.json"]), as: UTF8.self)
        XCTAssertTrue(open.contains("eyJsecret"))

        // And through the real zip path.
        let url = try exporter.export(snapshot, options: SessionExportOptions())
        let zip = try ZipReader(url: url)
        XCTAssertFalse(String(decoding: try zip.contents(of: "mock-rules.json"), as: UTF8.self).contains("eyJsecret"))
    }

    func testRulesExportIsMaskedOrNotAsAsked() throws {
        let rules = [tokenRule()]
        let masked = String(decoding: try XCTUnwrap(MockRulesTransfer.exportData(rules, masked: true)), as: UTF8.self)
        XCTAssertFalse(masked.contains("eyJsecret"))
        XCTAssertTrue(masked.contains(Redactor.mask))
        let open = String(decoding: try XCTUnwrap(MockRulesTransfer.exportData(rules, masked: false)), as: UTF8.self)
        XCTAssertTrue(open.contains("eyJsecret"))
    }

    // MARK: Each export gets its own folder; discard removes only that one

    func testEachExportGetsItsOwnFolderAndDiscardRemovesOnlyThatOne() throws {
        let root = makeTempDirectory().appendingPathComponent("bugeye-exports")
        let first = try ExportFiles.write(Data("a".utf8), named: "one.json", in: root)
        let second = try ExportFiles.write(Data("b".utf8), named: "one.json", in: root)
        XCTAssertNotEqual(first.deletingLastPathComponent(), second.deletingLastPathComponent())
        XCTAssertEqual(first.lastPathComponent, "one.json")
        let manager = FileManager.default
        XCTAssertTrue(manager.fileExists(atPath: first.path), "a later export does not delete an earlier one")
        XCTAssertTrue(manager.fileExists(atPath: second.path))

        ExportFiles.discard(first, in: root)
        XCTAssertFalse(manager.fileExists(atPath: first.deletingLastPathComponent().path))
        XCTAssertTrue(manager.fileExists(atPath: second.path))
    }

    func testDiscardLeavesFilesOutsideTheExportFolderAlone() throws {
        let root = makeTempDirectory().appendingPathComponent("bugeye-exports")
        let elsewhere = makeTempDirectory().appendingPathComponent("keep.txt")
        try Data("x".utf8).write(to: elsewhere)
        ExportFiles.discard(elsewhere, in: root)
        XCTAssertTrue(FileManager.default.fileExists(atPath: elsewhere.path))
        // Two levels down is not an export folder either.
        let deep = root.appendingPathComponent("a/b", isDirectory: true)
        try FileManager.default.createDirectory(at: deep, withIntermediateDirectories: true)
        try Data("x".utf8).write(to: deep.appendingPathComponent("f"))
        ExportFiles.discard(deep.appendingPathComponent("f"), in: root)
        XCTAssertTrue(FileManager.default.fileExists(atPath: deep.appendingPathComponent("f").path))
    }

    func testSweepRemovesEverythingLeftBehind() throws {
        let root = makeTempDirectory().appendingPathComponent("bugeye-exports")
        _ = try ExportFiles.write(Data("a".utf8), named: "a.json", in: root)
        _ = try ExportFiles.write(Data("b".utf8), named: "b.json", in: root)
        ExportFiles.sweep(root)
        XCTAssertFalse(FileManager.default.fileExists(atPath: root.path))
        ExportFiles.sweep(root)  // nothing there is fine
    }

    func testTwoSessionExportsDoNotDeleteEachOther() throws {
        let exporter = SessionExporter(clock: { ExportFixtures.base }, outputDirectory: makeTempDirectory().appendingPathComponent("out"))
        let first = try exporter.export(SessionSnapshot(), options: SessionExportOptions())
        let second = try exporter.export(SessionSnapshot(), options: SessionExportOptions())
        XCTAssertTrue(FileManager.default.fileExists(atPath: first.path))
        XCTAssertTrue(FileManager.default.fileExists(atPath: second.path))
        XCTAssertNotEqual(first, second)
    }

    func testACancelledJobIsMarkedAndTheFailureShowsTheRealReason() {
        let job = ExportJob()
        XCTAssertFalse(job.isCancelled)
        job.cancel()
        XCTAssertTrue(job.isCancelled)
        XCTAssertEqual(ShareSessionView.failureText(ZipArchive.Failure.tooLarge),
                       "Could not build the session file: the session is too large for one .bugeye file.")
        XCTAssertEqual(ShareSessionView.failureText(SessionExportError.manifestFailed),
                       "Could not build the session file: the manifest could not be written.")
    }

    // MARK: Discarding a screenshot clears it

    func testDiscardingTheScreenshotClearsIt() {
        let presenter = OverlayPresenter(resolver: PresentationHostResolver(scenes: { [] }, appWindow: { nil }), center: NotificationCenter())
        presenter.discardScreenshot()
        XCTAssertNil(presenter.appScreenshot)
    }

    // MARK: Copy JSON is the masked export record

    func testCopyJSONIsTheMaskedExportRecord() throws {
        let entry = EventEntry(name: "login", kind: "screen", timestamp: ExportFixtures.base,
                               properties: ["authToken": "t-1", "plan": "pro"],
                               deliveries: [EventDelivery(destination: "ads", status: .notSent, notes: ["consent"], droppedKeys: ["plan"])])
        let copied = try jsonObject(Data(entry.json.utf8))
        let expected = EventsExporter(masked: true).record(for: entry)
        XCTAssertEqual(copied["properties"] as? [String: String], ["authToken": Redactor.mask, "plan": "pro"])
        XCTAssertEqual(copied["category"] as? String, "screen")
        XCTAssertNil(copied["kind"], "the old key is gone")
        XCTAssertNil(copied["when"])
        XCTAssertEqual(copied["timestamp"] as? Int64, SpecJSON.milliseconds(entry.timestamp))
        XCTAssertEqual(NSDictionary(dictionary: copied), NSDictionary(dictionary: expected))
    }

    func testSdkEventCopyJSONUsesTheSameShapeAndMasks() throws {
        let event = SdkEvent(sdk: "mixpanel", name: "Tap", timestamp: ExportFixtures.base, distinctId: "u-9",
                             uuid: nil, isAutomatic: false,
                             properties: [.init(key: "password", value: "hunter2", group: "Event"), .init(key: "button", value: "buy", group: "Event")])
        let copied = try jsonObject(Data(event.json.utf8))
        XCTAssertEqual(copied["source"] as? String, "mixpanel")
        XCTAssertEqual(copied["properties"] as? [String: String], ["password": Redactor.mask, "button": "buy"])
        XCTAssertEqual((copied["meta"] as? [String: Any])?["distinctId"] as? String, "u-9")
        XCTAssertNil(copied["distinct_id"])
    }

    // MARK: URL fragments and regex caching

    func testAQuestionMarkInTheFragmentIsNotAQuery() {
        XCTAssertTrue(MockRule.queryItems(of: "https://x.test/#/a?b=1").isEmpty)
        XCTAssertEqual(MockRule.queryItems(of: "https://x.test/p?a=1#/f?b=2").map(\.name), ["a"])
        let rule = MockRule(name: "q", url: .init(value: "x.test"), query: [MockCondition(name: "b")], action: .passthrough)
        XCTAssertFalse(rule.matches(method: "GET", url: "https://x.test/#/a?b=1"))
    }

    func testARegexIsCompiledOnceAndAgainOnlyWhenItChanges() throws {
        let cache = MockRegexCache()
        let first = try XCTUnwrap(cache.regex(for: "a+", options: []))
        XCTAssertTrue(first === cache.regex(for: "a+", options: []))
        XCTAssertFalse(first === cache.regex(for: "a+", options: [.caseInsensitive]))
        XCTAssertNil(cache.regex(for: "(", options: []))
        XCTAssertNil(cache.regex(for: "(", options: []), "an invalid pattern stays invalid")

        let rule = MockRule(name: "r", url: .init(type: .regex, value: "/v\\d+/"), action: .passthrough)
        XCTAssertTrue(rule.matches(method: "GET", url: "https://a.test/v2/x"))
        var edited = rule
        edited.match.url.value = "/w\\d+/"
        XCTAssertFalse(edited.matches(method: "GET", url: "https://a.test/v2/x"))
        XCTAssertTrue(edited.matches(method: "GET", url: "https://a.test/w9/x"))
        XCTAssertTrue(rule.matches(method: "GET", url: "https://a.test/v2/x"), "the original still matches")
    }

    func testDelayIsClampedOnDecodeAndInTheEditor() throws {
        func decoded(_ delay: String) throws -> MockRule {
            let json = #"{"id":"6A1F9F0E-0000-4000-8000-000000000011","name":"d","delayMs":\#(delay),"match":{"url":{"type":"contains","value":"/x"}},"action":{"type":"passthrough"}}"#
            return try SpecJSON.makeDecoder().decode(MockRule.self, from: Data(json.utf8))
        }
        XCTAssertEqual(try decoded("9000000000000000").delayMs, 60_000)
        XCTAssertEqual(try decoded("60001").delayMs, 60_000)
        XCTAssertEqual(try decoded("250").delayMs, 250)
        XCTAssertEqual(MockEditorView.clampedDelay("9999999999999999999999"), 60_000)
        XCTAssertEqual(MockEditorView.clampedDelay("70000"), 60_000)
        XCTAssertEqual(MockEditorView.clampedDelay("-5"), 0)
        XCTAssertEqual(MockEditorView.clampedDelay("abc"), 0)
        XCTAssertEqual(MockEditorView.clampedDelay(" 1500 "), 1_500)
    }

    func testInvalidBase64IsABadRecordOnReadAndImport() throws {
        XCTAssertTrue(MockBodyEncoding.base64.accepts("aGk="))
        XCTAssertTrue(MockBodyEncoding.base64.accepts("aGk=\n"), "wrapped base64 is fine")
        XCTAssertTrue(MockBodyEncoding.base64.accepts(""))
        XCTAssertFalse(MockBodyEncoding.base64.accepts("not base64!"))
        XCTAssertTrue(MockBodyEncoding.utf8.accepts("not base64!"))

        func document(_ body: String) -> Data {
            Data(#"{"format":"bugeye/mock-rules","version":1,"rules":[{"id":"6A1F9F0E-0000-4000-8000-000000000011","name":"img","match":{"url":{"type":"contains","value":"/i"}},"action":{"type":"respond","status":200,"headers":[],"body":"\#(body)","bodyEncoding":"base64"}}]}"#.utf8)
        }
        let bad = try MockRulesTransfer.parse(document("@@@"))
        XCTAssertTrue(bad.rules.isEmpty)
        XCTAssertEqual(bad.skips.count, 1)
        XCTAssertEqual(bad.skips.first?.name, "img")
        XCTAssertTrue(try XCTUnwrap(bad.skips.first?.reason).contains("base64"))
        XCTAssertEqual(try MockRulesTransfer.parse(document("aGk=")).rules.count, 1)

        // On read: the file's other rules load, the bad one is skipped.
        let read = try SpecJSON.makeDecoder().decode(MockRulesDocument.self, from: document("@@@"))
        XCTAssertTrue(read.rules.isEmpty)
    }

    // MARK: Oversized files are refused and the copy deleted

    private func tempFile(bytes: Int) throws -> URL {
        let url = makeTempDirectory().appendingPathComponent("rules.json")
        try Data(repeating: 0x20, count: bytes).write(to: url)
        return url
    }

    func testAFilePastTheLimitIsRefusedAndTheCopyDeleted() throws {
        let url = try tempFile(bytes: MockRulesTransfer.maxImportBytes + 1)
        XCTAssertThrowsError(try MockRulesTransfer.readPickedCopy(at: url)) { XCTAssertEqual($0 as? MockImportError, .tooLarge) }
        XCTAssertFalse(FileManager.default.fileExists(atPath: url.path))
        XCTAssertThrowsError(try MockRulesTransfer.parse(Data(count: MockRulesTransfer.maxImportBytes + 1))) {
            XCTAssertEqual($0 as? MockImportError, .tooLarge)
        }
    }

    func testReadingThePickedCopyDeletesIt() throws {
        let url = makeTempDirectory().appendingPathComponent("rules.json")
        try Data("{}".utf8).write(to: url)
        XCTAssertEqual(try MockRulesTransfer.readPickedCopy(at: url), Data("{}".utf8))
        XCTAssertFalse(FileManager.default.fileExists(atPath: url.path))
        XCTAssertThrowsError(try MockRulesTransfer.readPickedCopy(at: url)) { XCTAssertEqual($0 as? MockImportError, .unreadableSource) }
    }

    func testImportKeepsEachRulesOwnEnabledStateAndSummarisesNamesSkipsAndNewIds() throws {
        let book = MockBook(fileURL: makeTempDirectory().appendingPathComponent("mock-rules.json"))
        let shared = UUID()
        var on = tokenRule(); on.id = shared; on.name = "On rule"
        var off = tokenRule(enabled: false); off.name = "Off rule"
        book.upsert(on)
        settle()
        let good = try XCTUnwrap(String(data: try XCTUnwrap(MockRulesTransfer.exportData([on, off], masked: false)), encoding: .utf8))
        let bad = #"{"id":"6A1F9F0E-0000-4000-8000-000000000011","name":"Broken","match":{"url":{"type":"nope","value":"/x"}},"action":{"type":"passthrough"}}"#
        let mixed = good.replacingOccurrences(of: #""rules":["#, with: #""rules":[\#(bad),"#)
        let summary = try book.importDocument(Data(mixed.utf8))
        settle()

        XCTAssertEqual(summary.names, ["On rule", "Off rule"])
        XCTAssertEqual(summary.renumbered, 1)
        XCTAssertEqual(summary.skips.count, 1)
        XCTAssertEqual(book.rules.map(\.enabled), [true, true, false], "imported rules keep their own state")
        let detail = summary.detail
        XCTAssertTrue(detail.contains("• On rule") && detail.contains("• Off rule"))
        XCTAssertTrue(detail.contains("#1 “Broken”"), detail)
        XCTAssertTrue(detail.contains("1 rule got a new id"), detail)
    }

    func testSkipReasonsNameTheProblem() throws {
        let rules = #"{"format":"bugeye/mock-rules","version":1,"rules":[{"id":"6A1F9F0E-0000-4000-8000-000000000011","name":"half","match":{"url":{"type":"contains","value":"/x"}}},42]}"#
        let parsed = try MockRulesTransfer.parse(Data(rules.utf8))
        XCTAssertEqual(parsed.skips.map(\.position), [1, 2])
        XCTAssertEqual(parsed.skips[0].reason, "missing “action”")
        XCTAssertEqual(parsed.skips[0].name, "half")
        XCTAssertNil(parsed.skips[1].name)
    }

    // MARK: HAR entries record the mock rule whenever its id is known

    private func harEntry(_ exchange: HttpExchange) throws -> [String: Any] {
        let log = try XCTUnwrap(HarExporter(masked: true).document(for: [exchange])["log"] as? [String: Any])
        return try XCTUnwrap((log["entries"] as? [[String: Any]])?.first)
    }

    func testMockIsWrittenWheneverTheRuleIdIsKnown() throws {
        var call = ExportFixtures.completed(ExportFixtures.exchange(url: "https://a.test/m"))
        let id = UUID()
        call.mockRuleId = id
        let mock = try XCTUnwrap((try harEntry(call)["_bugeye"] as? [String: Any])?["mock"] as? [String: Any])
        XCTAssertEqual(mock["ruleId"] as? String, SpecJSON.string(id))
        XCTAssertEqual(mock["ruleName"] as? String, "")
        XCTAssertEqual(mock["action"] as? String, "respond")
    }

    func testBodyStatesCarryByteCountAndReasonWhenKnown() throws {
        let big = ExportFixtures.completed(ExportFixtures.exchange("POST", url: "https://a.test/b", body: .tooLarge(bytes: 9_000_000)),
                                           body: .binary(bytes: 7_000_000, base64: nil))
        let custom = try XCTUnwrap(try harEntry(big)["_bugeye"] as? [String: Any])
        let request = try XCTUnwrap(custom["requestBodyState"] as? [String: Any])
        XCTAssertEqual(request["byteCount"] as? Int, 9_000_000)
        XCTAssertNotNil(request["reason"] as? String)
        let response = try XCTUnwrap(custom["responseBodyState"] as? [String: Any])
        XCTAssertEqual(response["byteCount"] as? Int, 7_000_000)
        XCTAssertNotNil(response["reason"] as? String)

        let unread = ExportFixtures.completed(ExportFixtures.exchange(url: "https://a.test/u"), body: .notReadable(reason: "stream"))
        let entry = try harEntry(unread)
        XCTAssertEqual((entry["response"] as? [String: Any])?["bodySize"] as? Int, -1, "unknown size")
        XCTAssertEqual(((entry["_bugeye"] as? [String: Any])?["responseBodyState"] as? [String: Any])?["reason"] as? String, "stream")
    }
}
