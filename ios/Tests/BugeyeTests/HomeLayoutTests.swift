import XCTest

@testable import Bugeye

final class HomeLayoutTests: XCTestCase {
    private let defaults = ["network", "mocks", "activity", "links", "section:Account", "section:Orders"]

    func testNoFileKeepsTheDefaultOrder() {
        let layout = HomeLayout()
        XCTAssertEqual(layout.shown(defaults), defaults)
        XCTAssertEqual(layout.hiddenIds(defaults), [])
        XCTAssertTrue(layout.isDefault)
    }

    func testSavedOrderWinsAndUnknownIdsAreIgnored() {
        let layout = HomeLayout(order: ["links", "gone", "network", "section:Orders", "links"], hidden: ["nope"])
        XCTAssertEqual(
            layout.shown(defaults), ["links", "network", "section:Orders", "mocks", "activity", "section:Account"])
        XCTAssertEqual(layout.hiddenIds(defaults), [])
    }

    func testNewToolsAreAppendedInDefaultOrder() {
        let layout = HomeLayout(order: ["links", "network"])
        XCTAssertEqual(
            layout.shown(defaults + ["flags"]),
            ["links", "network", "mocks", "activity", "section:Account", "section:Orders", "flags"])
    }

    func testHiddenWinsAndTheTrayFollowsTheOrder() {
        let layout = HomeLayout(order: ["links", "network", "mocks"], hidden: ["network", "section:Orders", "links"])
        XCTAssertEqual(layout.shown(defaults), ["mocks", "activity", "section:Account"])
        XCTAssertEqual(layout.hiddenIds(defaults), ["links", "network", "section:Orders"])
    }

    func testAnEmptyOrderIsTheDefaultEvenWithHiddenIds() {
        let layout = HomeLayout(order: [], hidden: ["network"])
        XCTAssertTrue(layout.isDefault)
        XCTAssertEqual(layout.shown(defaults), defaults)
    }

    func testMovingStaysInsideTheGroup() {
        let moved = HomeLayout().moving("links", onto: "mocks", in: defaults)
        XCTAssertEqual(
            moved.shown(defaults), ["network", "links", "mocks", "activity", "section:Account", "section:Orders"])
        let down = HomeLayout().moving("network", onto: "activity", in: defaults)
        XCTAssertEqual(down.shown(defaults).prefix(3), ["mocks", "activity", "network"])
        let blocked = HomeLayout().moving("links", onto: "section:Account", in: defaults)
        XCTAssertEqual(blocked, HomeLayout())
    }

    func testMovingByAStepSkipsHiddenBoxesAndStopsAtTheEnds() throws {
        let hidden = HomeLayout().hiding("mocks", in: defaults)
        let down = try XCTUnwrap(hidden.moving("network", by: 1, in: defaults))
        XCTAssertEqual(down.shown(defaults).prefix(3), ["activity", "network", "links"])
        XCTAssertNil(HomeLayout().moving("network", by: -1, in: defaults))
        XCTAssertNil(HomeLayout().moving("section:Orders", by: 1, in: defaults))
        let up = try XCTUnwrap(HomeLayout().moving("section:Orders", by: -1, in: defaults))
        XCTAssertEqual(up.shown(defaults).suffix(2), ["section:Orders", "section:Account"])
    }

    func testHidingAndRestoringPutsTheBoxAtTheEndOfItsGroup() {
        let off = HomeLayout().hiding("network", in: defaults)
        XCTAssertEqual(off.hiddenIds(defaults), ["network"])
        XCTAssertEqual(off.shown(defaults), ["mocks", "activity", "links", "section:Account", "section:Orders"])
        let back = off.restoring("network", in: defaults)
        XCTAssertEqual(back.hiddenIds(defaults), [])
        XCTAssertEqual(back.resolved(defaults).order.prefix(4).last, "network")
        XCTAssertEqual(
            back.shown(defaults).filter { !HomeLayout.isSection($0) }, ["mocks", "activity", "links", "network"])
    }

    func testResolvedWritesToolsThenSectionsEachShownThenHidden() {
        let layout = HomeLayout(
            order: ["section:Orders", "links", "gone", "mocks"], hidden: ["mocks", "section:Orders"])
        let resolved = layout.resolved(defaults)
        XCTAssertEqual(
            resolved.order, ["links", "network", "activity", "mocks", "section:Account", "section:Orders"])
        XCTAssertEqual(resolved.hidden, ["mocks", "section:Orders"])
    }

    func testHidingAMainTilePromotesTheNextOne() {
        let hidden = HomeLayout().hiding("network", in: defaults)
        XCTAssertEqual(hidden.shown(defaults).prefix(4), ["mocks", "activity", "links", "section:Account"])
    }
}

final class HomeLayoutStoreTests: XCTestCase {
    private var url: URL!

    override func setUp() {
        super.setUp()
        url = makeTempDirectory().appendingPathComponent("home-layout.json")
    }

    private func json() throws -> [String: Any] {
        try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
    }

    func testNoFileMeansDefault() {
        let store = HomeLayoutStore(fileURL: url)
        XCTAssertTrue(store.layout.isDefault)
        XCTAssertNil(store.readOnlyReason)
    }

    func testSaveRoundTripsAsV1() throws {
        let layout = HomeLayout(order: ["links", "section:Orders", "network"], hidden: ["mocks"])
        HomeLayoutStore(fileURL: url).save(layout)
        settle()
        let object = try json()
        XCTAssertEqual(object["version"] as? Int, 1)
        XCTAssertEqual(object["order"] as? [String], ["links", "section:Orders", "network"])
        XCTAssertEqual(object["hidden"] as? [String], ["mocks"])
        XCTAssertEqual(HomeLayoutStore(fileURL: url).layout, layout)
    }

    func testTheFileHasNoFormatKey() throws {
        HomeLayoutStore(fileURL: url).save(HomeLayout(order: ["links"], hidden: []))
        settle()
        XCTAssertEqual(Set(try json().keys), ["version", "order", "hidden"])
    }

    func testTheExactDocumentIsRead() throws {
        try Data(#"{"version":1,"order":["links","network"],"hidden":["network"]}"#.utf8).write(to: url)
        XCTAssertEqual(
            HomeLayoutStore(fileURL: url).layout, HomeLayout(order: ["links", "network"], hidden: ["network"]))
    }

    func testSchemaFailuresAreSetAside() throws {
        for text in [
            #"{"version":1,"order":["links"]}"#, #"{"version":1,"order":"links","hidden":[]}"#,
            #"{"version":1,"order":[""],"hidden":[]}"#, #"{"version":1,"order":["links",3],"hidden":[]}"#
        ] {
            try Data(text.utf8).write(to: url)
            XCTAssertTrue(HomeLayoutStore(fileURL: url).layout.isDefault, text)
            XCTAssertFalse(FileManager.default.fileExists(atPath: url.path), text)
        }
    }

    func testCorruptFileFallsBackAndIsKeptAside() throws {
        try Data("not json".utf8).write(to: url)
        let store = HomeLayoutStore(fileURL: url)
        XCTAssertTrue(store.layout.isDefault)
        let names = try FileManager.default.contentsOfDirectory(atPath: url.deletingLastPathComponent().path)
        XCTAssertTrue(names.contains { $0.hasPrefix("home-layout.json.unreadable-") })
        store.save(HomeLayout(order: ["links"]))
        settle()
        XCTAssertEqual(try json()["order"] as? [String], ["links"])
    }

    func testNewerVersionFallsBackAndIsKeptUntilTheNextSave() throws {
        let text = #"{"version":2,"order":["links"],"hidden":[]}"#
        try Data(text.utf8).write(to: url)
        let store = HomeLayoutStore(fileURL: url)
        XCTAssertTrue(store.layout.isDefault)
        settle()
        XCTAssertEqual(try String(contentsOf: url, encoding: .utf8), text)
        store.save(HomeLayout(order: ["network"], hidden: []))
        settle()
        XCTAssertEqual(try json()["version"] as? Int, 1)
        XCTAssertEqual(try json()["order"] as? [String], ["network"])
    }

    func testUnknownKeysAreIgnoredAndTheFileStaysWritable() throws {
        try Data(#"{"version":1,"order":["links"],"hidden":[],"density":"tight"}"#.utf8).write(to: url)
        let store = HomeLayoutStore(fileURL: url)
        XCTAssertEqual(store.layout.order, ["links"])
        store.save(HomeLayout(order: ["network"], hidden: []))
        settle()
        XCTAssertEqual(try json()["order"] as? [String], ["network"])
    }

    func testResetRemovesTheFile() {
        let store = HomeLayoutStore(fileURL: url)
        store.save(HomeLayout(order: ["links"]))
        settle()
        XCTAssertTrue(FileManager.default.fileExists(atPath: url.path))
        store.reset()
        settle()
        XCTAssertTrue(store.layout.isDefault)
        XCTAssertFalse(FileManager.default.fileExists(atPath: url.path))
        XCTAssertTrue(HomeLayoutStore(fileURL: url).layout.isDefault)
    }
}
