import XCTest
@testable import Bugeye

final class MockTransferTests: XCTestCase {

    private func book() -> (MockBook, URL) {
        let url = makeTempDirectory().appendingPathComponent("mock-rules.json")
        return (MockBook(fileURL: url), url)
    }

    private func rule(_ name: String, id: UUID = UUID()) -> MockRule {
        MockRule(
            id: id, name: name, method: "GET", url: .init(type: .prefix, value: "https://a.test/\(name)"),
            query: [MockCondition(name: "v", value: "1")],
            action: .respond(
                status: 201, headers: [MockHeader(name: "Content-Type", value: "application/json")], body: "{}"),
            delayMs: 300)
    }

    func testExportThenImportRoundTripsEveryRule() throws {
        let (source, _) = book()
        source.upsert(rule("one"))
        source.upsert(MockRule(name: "down", url: .init(value: "/x"), action: .fail(error: .custom, message: "boom")))
        source.upsert(
            MockRule(name: "slow", enabled: false, url: .init(value: "/y"), action: .passthrough, delayMs: 2000))
        settle()
        let data = try XCTUnwrap(MockRulesTransfer.exportData(source.rules, masked: false))

        let (target, _) = book()
        settle()
        let summary = try target.importDocument(data)
        settle()
        XCTAssertEqual(summary, MockImportSummary(added: 3, skipped: 0, renumbered: 0, names: ["one", "down", "slow"]))
        XCTAssertEqual(target.rules, source.rules)
    }

    func testTheExportedDocumentIsTheSpecEnvelope() throws {
        let data = try XCTUnwrap(MockRulesTransfer.exportData([rule("one")], masked: false))
        let object = try jsonObject(data)
        XCTAssertEqual(object["format"] as? String, "bugeye/mock-rules")
        XCTAssertEqual(object["version"] as? Int, 1)
        XCTAssertEqual((object["rules"] as? [Any])?.count, 1)
    }

    func testANewerVersionIsRejectedWithAClearError() throws {
        let (target, url) = book()
        target.upsert(rule("keep"))
        settle()
        let data = Data(#"{"format":"bugeye/mock-rules","version":2,"rules":[]}"#.utf8)
        XCTAssertThrowsError(try target.importDocument(data)) { error in
            XCTAssertEqual(error as? MockImportError, .newerVersion(2))
            XCTAssertTrue((error as? MockImportError)?.message.contains("newer Bugeye") == true)
        }
        settle()
        XCTAssertEqual(target.rules.map(\.name), ["keep"], "nothing is touched")
        XCTAssertTrue(FileManager.default.fileExists(atPath: url.path))
    }

    func testAnotherFormatOrGarbageIsRejected() throws {
        let (target, _) = book()
        for text in [
            "not json", #"{"format":"bugeye/flags","version":1,"overrides":{}}"#,
            #"{"format":"bugeye/mock-rules","version":1}"#, "[]"
        ] {
            XCTAssertThrowsError(try target.importDocument(Data(text.utf8)), text) { error in
                XCTAssertEqual(error as? MockImportError, .unreadable)
            }
        }
    }

    func testABadRuleIsSkippedAndCounted() throws {
        let good = try XCTUnwrap(
            String(data: try XCTUnwrap(MockRulesTransfer.exportData([rule("good")], masked: false)), encoding: .utf8))
        let bad =
            #"{"id":"not-a-uuid","name":"bad","match":{"url":{"type":"contains","value":"/x"}},"action":{"type":"passthrough"}}"#
        let noAction =
            #"{"id":"6A1F9F0E-0000-4000-8000-000000000011","name":"half","match":{"url":{"type":"contains","value":"/x"}}}"#
        let mixed = good.replacingOccurrences(of: #""rules":["#, with: #""rules":[\#(bad),\#(noAction),"#)
        let (target, _) = book()
        settle()
        let summary = try target.importDocument(Data(mixed.utf8))
        XCTAssertEqual(summary.added, 1)
        XCTAssertEqual(summary.skipped, 2)
        XCTAssertEqual(summary.message, "Imported 1 rule, skipped 2 invalid")
        settle()
        XCTAssertEqual(target.rules.map(\.name), ["good"])
    }

    func testCollidingIdsGetNewOnesAndNothingIsWiped() throws {
        let shared = UUID()
        let (target, url) = book()
        target.upsert(rule("existing", id: shared))
        settle()
        // Two incoming rules: one reuses the existing id, and a second pair shares an id between themselves.
        let twin = UUID()
        let data = try XCTUnwrap(
            MockRulesTransfer.exportData(
                [rule("clash", id: shared), rule("a", id: twin), rule("b", id: twin)], masked: false))
        let summary = try target.importDocument(data)
        settle()

        XCTAssertEqual(summary, MockImportSummary(added: 3, skipped: 0, renumbered: 2, names: ["clash", "a", "b"]))
        XCTAssertEqual(target.rules.map(\.name), ["existing", "clash", "a", "b"], "appended after what was there")
        XCTAssertEqual(Set(target.rules.map(\.id)).count, 4, "every id is unique")
        XCTAssertEqual(target.rules[0].id, shared, "the existing rule keeps its id")
        XCTAssertEqual(target.rules[2].id, twin, "the first of the twins keeps its id")

        // And it was persisted.
        let reloaded = MockBook(fileURL: url)
        settle()
        XCTAssertEqual(reloaded.rules.map(\.name), ["existing", "clash", "a", "b"])
    }

    func testImportingTheSameDocumentTwiceAppendsACopy() throws {
        let (target, _) = book()
        let data = try XCTUnwrap(MockRulesTransfer.exportData([rule("one")], masked: false))
        _ = try target.importDocument(data)
        let second = try target.importDocument(data)
        settle()
        XCTAssertEqual(second.renumbered, 1)
        XCTAssertEqual(target.rules.count, 2)
    }
}
