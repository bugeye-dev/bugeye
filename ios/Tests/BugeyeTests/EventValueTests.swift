import XCTest
@testable import Bugeye

final class EventValueTests: XCTestCase {

    private let specDirectory = URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
        .appendingPathComponent("spec")

    private func normalized(_ value: Any) -> EventValue {
        EventValue.properties(from: ["v": value])["v"] ?? .null
    }

    // MARK: Types

    func testBooleansAreToldApartFromNumbers() {
        XCTAssertEqual(normalized(true), .bool(true))
        XCTAssertEqual(normalized(NSNumber(value: true)), .bool(true))
        XCTAssertEqual(normalized(NSNumber(value: false)), .bool(false))
        XCTAssertEqual(normalized(kCFBooleanTrue as Any), .bool(true))
        XCTAssertEqual(normalized(1), .int(1))
        XCTAssertEqual(normalized(NSNumber(value: 1)), .int(1))
        XCTAssertEqual(normalized(NSNumber(value: 0)), .int(0))
        XCTAssertEqual(normalized(NSNumber(value: Int8(1))), .int(1))
        XCTAssertEqual(normalized(NSNumber(value: UInt8(0))), .int(0))
    }

    func testBooleansInsideAnArrayFromObjectiveC() {
        let array = NSArray(array: [NSNumber(value: true), NSNumber(value: 1)])
        XCTAssertEqual(normalized(array), [true, 1])
    }

    func testNumbersKeepTheirKind() {
        XCTAssertEqual(normalized(7), .int(7))
        XCTAssertEqual(normalized(Int64(9_007_199_254_740_993)), .int(9_007_199_254_740_993))
        XCTAssertEqual(normalized(UInt64.max), .uint(UInt64.max))
        XCTAssertEqual(normalized(1.5), .double(1.5))
        XCTAssertEqual(normalized(Float(0.1)), .double(0.1))
        XCTAssertEqual(normalized(Decimal(string: "2.5")!), .double(2.5))
    }

    func testNonFiniteNumbersBecomeStrings() {
        XCTAssertEqual(normalized(Double.nan), "NaN")
        XCTAssertEqual(normalized(Double.infinity), "Infinity")
        XCTAssertEqual(normalized(-Double.infinity), "-Infinity")
        XCTAssertEqual(normalized(Float.nan), "NaN")
    }

    func testNullsAndOptionals() {
        XCTAssertEqual(normalized(NSNull()), .null)
        let missing: Int? = nil
        XCTAssertEqual(normalized(missing as Any), .null)
        let present: Int? = 4
        XCTAssertEqual(normalized(present as Any), .int(4))
    }

    func testDatesAreIsoWithMillisecondsInUtc() {
        XCTAssertEqual(normalized(Date(timeIntervalSince1970: 1_796_464_800)), "2026-12-05T10:00:00.000Z")
        XCTAssertEqual(normalized(Date(timeIntervalSince1970: 1_796_464_800.0121)), "2026-12-05T10:00:00.012Z")
    }

    func testOtherValuesBecomeTheirDescription() {
        let id = UUID()
        XCTAssertEqual(normalized(id), .string("\(id)"))
        XCTAssertEqual(normalized(URL(string: "https://a.test/x")!), .string("https://a.test/x"))
    }

    func testNonStringDictionaryKeysAreStringified() {
        XCTAssertEqual(normalized([1: "a"] as [Int: Any]), ["1": "a"])
    }

    // MARK: Nesting

    func testNestingIsKeptDownToFourLevels() {
        let value: [String: Any] = ["l1": ["l2": ["l3": ["l4": "leaf"]]]]
        XCTAssertEqual(EventValue.properties(from: value),
                       ["l1": ["l2": ["l3": ["l4": "leaf"]]]])
    }

    func testAContainerBelowTheFourthLevelIsWrittenAsJsonText() {
        let value: [String: Any] = ["l1": ["l2": ["l3": ["l4": ["l5": ["deep": 1, "nan": Double.nan]]]]]]
        let properties = EventValue.properties(from: value)
        XCTAssertEqual(properties, ["l1": ["l2": ["l3": ["l4": ["l5": .string(#"{"deep":1,"nan":"NaN"}"#)]]]]])
    }

    func testAnArrayBelowTheFourthLevelIsWrittenAsJsonText() {
        let value: [String: Any] = ["l1": ["l2": ["l3": [[["a", 1]]]]]]
        XCTAssertEqual(EventValue.properties(from: value),
                       ["l1": ["l2": ["l3": [[.string(#"["a",1]"#)]]]]])
    }

    // MARK: Spec fixtures

    func testEventFixturesRoundTripExactly() throws {
        let directory = specDirectory.appendingPathComponent("fixtures/valid")
        let files = try FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)
            .filter { $0.lastPathComponent.hasPrefix("event") }
        XCTAssertFalse(files.isEmpty)
        var checked = 0
        for file in files {
            let object = try JSONSerialization.jsonObject(with: Data(contentsOf: file))
            let records = (object as? [String: Any]).flatMap { $0["events"] as? [[String: Any]] } ?? [object as? [String: Any]].compactMap { $0 }
            for record in records {
                guard let properties = record["properties"] as? [String: Any] else { continue }
                let written = EventValue.foundation(EventValue.properties(from: properties))
                XCTAssertEqual(NSDictionary(dictionary: written), NSDictionary(dictionary: properties), file.lastPathComponent)
                checked += 1
            }
        }
        XCTAssertGreaterThan(checked, 3)
    }

    func testTypesSurviveTheExportedJson() throws {
        let entry = EventEntry(name: "typed", kind: "event", timestamp: ExportFixtures.base,
                               properties: EventValue.properties(from: ["n": 1, "f": 2.5, "b": false, "z": NSNull(),
                                                                         "big": Int64(9_007_199_254_740_993), "s": "1"]),
                               deliveries: [])
        let copied = try jsonObject(Data(entry.json.utf8))
        let properties = try XCTUnwrap(copied["properties"] as? [String: Any])
        XCTAssertEqual(properties["n"] as? Int, 1)
        XCTAssertEqual(properties["f"] as? Double, 2.5)
        XCTAssertEqual(properties["b"] as? Bool, false)
        XCTAssertTrue(properties["z"] is NSNull)
        XCTAssertEqual((properties["big"] as? NSNumber)?.int64Value, 9_007_199_254_740_993)
        XCTAssertEqual(properties["s"] as? String, "1")
        let text = entry.json
        XCTAssertTrue(text.contains("\"b\" : false"), text)
        XCTAssertTrue(text.contains("9007199254740993"), text)
    }

    // MARK: Masking

    func testSensitiveKeysAreMaskedAtAnyDepth() {
        let properties: [String: EventValue] = [
            "user": ["name": "ann", "auth": ["token": "t-1", "kind": "bearer"]],
            "list": [["password": "p", "ok": 1]],
            "refreshToken": ["a": 1, "b": [2]]
        ]
        let masked = EventValue.masked(properties)
        XCTAssertEqual(masked["user"], ["name": "ann", "auth": .string(Redactor.mask)])
        XCTAssertEqual(masked["list"], [["password": .string(Redactor.mask), "ok": 1]])
        XCTAssertEqual(masked["refreshToken"], .string(Redactor.mask), "a container under a sensitive key is masked whole")
    }

    func testStringsHoldingJsonGoThroughTheBodyRule() {
        let masked = EventValue.masked(["payload": .string(#"{"user":"ann","password":"hunter2"}"#),
                                        "plain": "password is a word here"])
        XCTAssertEqual(masked["payload"], .string(#"{"user":"ann","password":"••••"}"#))
        XCTAssertEqual(masked["plain"], "password is a word here")
    }

    func testMaskingReachesJsonTextInsideNestedValues() {
        let masked = EventValue.masked(["a": ["b": [.string(#"[{"secret":"s","k":1}]"#)]]])
        XCTAssertEqual(masked["a"], ["b": [.string(#"[{"secret":"••••","k":1}]"#)]])
    }

    func testExportMasksNestedValuesAndKeepsTypes() throws {
        let entry = EventEntry(name: "login", kind: "event", timestamp: ExportFixtures.base,
                               properties: EventValue.properties(from: ["req": ["headers": ["authorization": "Bearer x", "n": 3]]]),
                               deliveries: [])
        let masked = try XCTUnwrap(EventsExporter(masked: true).record(for: entry)["properties"] as? [String: Any])
        XCTAssertEqual(NSDictionary(dictionary: masked), ["req": ["headers": ["authorization": Redactor.mask, "n": 3]]] as NSDictionary)
        let open = try XCTUnwrap(EventsExporter(masked: false).record(for: entry)["properties"] as? [String: Any])
        XCTAssertEqual(NSDictionary(dictionary: open), ["req": ["headers": ["authorization": "Bearer x", "n": 3]]] as NSDictionary)
    }

    // MARK: Search

    func testSearchFindsPropertyKeysAndNestedValues() {
        let entry = EventEntry(name: "n", kind: "event", timestamp: Date(),
                               properties: EventValue.properties(from: ["plan": "gold", "cart": ["items": [["sku": "ABC-1"]]], "count": 42]),
                               deliveries: [])
        XCTAssertTrue(entry.matches(query: "GOLD"))
        XCTAssertTrue(entry.matches(query: "plan"))
        XCTAssertTrue(entry.matches(query: "abc-1"))
        XCTAssertTrue(entry.matches(query: "sku"))
        XCTAssertTrue(entry.matches(query: "42"))
        XCTAssertFalse(entry.matches(query: "silver"))
    }

    func testDisplayTextIndentsContainers() {
        XCTAssertEqual(EventValue.int(3).displayText, "3")
        XCTAssertEqual(EventValue.null.displayText, "null")
        XCTAssertTrue(EventValue.array([1, 2]).displayText.contains("\n"))
    }
}
