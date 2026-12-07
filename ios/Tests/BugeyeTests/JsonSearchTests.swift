import XCTest

@testable import Bugeye

final class JsonSearchTests: XCTestCase {
    private let document = JsonDocument.make(
        #"{"Item":"item ITEM","list":[{"name":"Café"},{"name":"CAFÉ au lait"}],"aaaa":"aa"}"#)

    private func found(_ query: String, limit: Int = JsonMatches.limit) -> [String] {
        JsonSearch.find(query, in: document, limit: limit).ranges.map {
            String(decoding: document.bytes[$0], as: UTF8.self)
        }
    }

    func testMatchesIgnoreCase() {
        XCTAssertEqual(found("item"), ["Item", "item", "ITEM"])
        XCTAssertEqual(found("ITEM"), ["Item", "item", "ITEM"])
    }

    func testUnicodeLettersIgnoreCaseToo() {
        XCTAssertEqual(found("café"), ["Café", "CAFÉ"])
        let greeting = JsonDocument.make(#"["Привет", "ПРИВЕТ", "Γειά"]"#)
        XCTAssertEqual(JsonSearch.find("привет", in: greeting).count, 2)
        XCTAssertEqual(JsonSearch.find("ΓΕΙΆ", in: greeting).count, 1)
        XCTAssertEqual(JsonSearch.fold(Array("ÀÉÎ ☕️ Ω".utf8)), Array("àéî ☕️ ω".utf8))
    }

    func testMatchesDoNotOverlapAndCountEveryLine() {
        XCTAssertEqual(found("aa").count, 3, "two in the key, one in the value")
        XCTAssertEqual(found("\"name\"").count, 2)
    }

    func testBlankQueriesFindNothing() {
        XCTAssertTrue(found("").isEmpty)
        XCTAssertTrue(found("   ").isEmpty)
        XCTAssertTrue(found("a\nb").isEmpty, "a match never spans two lines")
    }

    func testTheSearchStopsAtItsLimit() {
        let matches = JsonSearch.find("a", in: document, limit: 2)
        XCTAssertEqual(matches.count, 2)
        XCTAssertTrue(matches.capped)
    }

    func testMarksAreClippedToTheirRow() {
        let long = String(repeating: "ab", count: 1_000)
        let wide = JsonDocument.make(#"{"k":""# + long + #""}"#)
        let matches = JsonSearch.find("ba", in: wide)
        XCTAssertEqual(matches.count, 999)
        let crossing = (1..<wide.rowCount).first { wide.rowContinues[$0] }!
        let start = Int(wide.rowStarts[crossing])
        let before = matches.marks(from: Int(wide.rowStarts[crossing - 1]), to: start, current: nil).all
        let after = matches.marks(from: start, to: Int(wide.rowEnds[crossing]), current: 0).all
        XCTAssertTrue(before.allSatisfy { $0.upperBound <= start })
        XCTAssertTrue(after.allSatisfy { $0.lowerBound >= start })
    }

    @MainActor func testFindCountsStepsAndWraps() async throws {
        let find = BodyFind()
        find.attach(document)
        find.type("ITEM")
        try await waitUntil { find.isActive }
        XCTAssertEqual(find.counter, "1 of 3")
        find.step(-1)
        XCTAssertEqual(find.counter, "3 of 3", "stepping back from the first wraps to the last")
        find.step(1)
        XCTAssertEqual(find.current, 0)
        find.type("zzz")
        try await waitUntil { find.matches.isEmpty }
        XCTAssertEqual(find.counter, "No matches")
    }

    @MainActor func testOnlyTheLastQueryLands() async throws {
        let find = BodyFind()
        find.attach(document)
        for prefix in ["c", "ca", "caf"] { find.type(prefix) }
        find.type("café")
        try await waitUntil { find.isActive }
        XCTAssertEqual(find.matches.count, 2)
    }

    func testSearchAMegabyte() {
        let big = JsonDocument.make(JsonFormatterTests.megabyte)
        _ = big.folded
        var count = 0
        // Folds again each time, so this is the cost of a first search.
        measure {
            _ = JsonSearch.fold(big.bytes)
            count = JsonSearch.find("item 12", in: big).count + JsonSearch.find("CAFÉ", in: big).count
        }
        XCTAssertGreaterThan(count, 0)
    }

    @MainActor private func waitUntil(_ condition: @MainActor () -> Bool) async throws {
        let end = Date().addingTimeInterval(2)
        while !condition() {
            guard Date() < end else { return XCTFail("timed out") }
            try await Task.sleep(nanoseconds: 10_000_000)
        }
    }
}
