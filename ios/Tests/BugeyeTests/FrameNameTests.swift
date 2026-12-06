import XCTest

@testable import Bugeye

final class FrameNameTests: XCTestCase {
    private func name(_ symbol: String, module: String? = nil) -> String {
        FrameName.readable(symbol, module: module)
    }

    func testMethodsLoseTheModuleAndSignature() {
        XCTAssertEqual(name("MyApp.HomeViewModel.load() -> ()"), "HomeViewModel.load")
        XCTAssertEqual(name("MyApp.Store.fetch(id: Swift.Int, force: Swift.Bool) -> Swift.String"), "Store.fetch")
        XCTAssertEqual(name("static MyApp.Cache.warm() -> ()"), "Cache.warm")
        XCTAssertEqual(name("MyApp.Outer.Inner.run() -> ()"), "Inner.run")
    }

    func testClosuresAreNamedByTheirOwner() {
        XCTAssertEqual(name("closure #1 in MyApp.HomeView.body.getter : some SwiftUI.View"), "HomeView.body")
        XCTAssertEqual(name("closure #2 (Swift.Int) -> () in MyApp.Feed.refresh() -> ()"), "Feed.refresh")
        XCTAssertEqual(name("implicit closure #1 in closure #1 in MyApp.Feed.refresh() -> ()"), "Feed.refresh")
        XCTAssertEqual(name("partial apply for closure #1 in MyApp.Feed.refresh() -> ()"), "Feed.refresh")
        XCTAssertEqual(name("inner #1 (_: Swift.Int) in MyApp.Feed.refresh() -> ()"), "Feed.refresh")
    }

    func testSwiftUIBodiesAndAccessors() {
        XCTAssertEqual(name("MyApp.HomeView.body.getter : some SwiftUI.View"), "HomeView.body")
        XCTAssertEqual(name("MyApp.Model.value.setter : Swift.Int"), "Model.value")
        XCTAssertEqual(name("MyApp.Model.__allocating_init() -> MyApp.Model"), "Model.init")
        XCTAssertEqual(
            name("protocol witness for SwiftUI.View.body.getter in conformance MyApp.HomeView : SwiftUI.View in MyApp"),
            "HomeView.body")
    }

    func testGenericNoiseAndSpecializationAreDropped() {
        XCTAssertEqual(name("MyApp.Box<A>.unwrap() -> A"), "Box.unwrap")
        XCTAssertEqual(name("specialized MyApp.Box.unwrap() -> Swift.Int"), "Box.unwrap")
        XCTAssertEqual(
            name("generic specialization <Swift.Int> of MyApp.Box.unwrap() -> Swift.Int"), "Box.unwrap")
        XCTAssertEqual(name("(extension in MyApp):Swift.Array<A>.sortedByName() -> [A]"), "Array.sortedByName")
    }

    func testATopLevelFunctionKeepsOnlyItsOwnName() {
        XCTAssertEqual(name("MyApp.crunch(_: Swift.Int) -> ()", module: "MyApp"), "crunch")
        XCTAssertEqual(name("MyApp.crunch(_: Swift.Int) -> ()", module: "My-App"), "MyApp.crunch")
        XCTAssertEqual(name("objc_msgSend"), "objc_msgSend")
    }

    func testDetailTitles() {
        XCTAssertEqual(CrashEntry.Kind.hang.detailTitle, "Freeze")
        XCTAssertEqual(CrashEntry.Kind.abnormalExit.detailTitle, "Abnormal exit")
        XCTAssertEqual(CrashEntry.Kind.uncaught.detailTitle, "Uncaught")
    }
}
