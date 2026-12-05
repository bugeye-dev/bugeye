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

    // MARK: M2-01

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
}
