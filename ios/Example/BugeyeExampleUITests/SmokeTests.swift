import XCTest

final class SmokeTests: ExampleUITestCase {
    func testOpenNetworkListAndDetail() {
        launch()
        app.buttons["GET /get"].tap()
        openBugeye()
        app.buttons["bugeye.card.network"].tap()
        let call = app.buttons["bugeye.network.call"].firstMatch
        XCTAssertTrue(call.waitForExistence(timeout: 30), "no captured call appeared")
        call.tap()
        XCTAssertTrue(app.buttons["Response"].waitForExistence(timeout: 5))
        back()
        XCTAssertTrue(app.buttons["bugeye.network.call"].firstMatch.waitForExistence(timeout: 5))
        back()
        XCTAssertTrue(app.buttons["bugeye.card.network"].waitForExistence(timeout: 5))
    }

    func testFindKeepsTheKeyboardForReturnAndPutsItAwayOnScrollOrTap() {
        launch(["-demo", "-demoFeedAt", "600"])
        let bubble = app.descendants(matching: .any)["Bubble"]
        XCTAssertTrue(bubble.waitForExistence(timeout: 5), "No bubble")
        bubble.tap()
        app.buttons["bugeye.card.network"].tap()
        let products = app.buttons.matching(
            NSPredicate(format: "identifier == 'bugeye.network.call' AND label CONTAINS '/v1/products'")
        ).firstMatch
        XCTAssertTrue(products.waitForExistence(timeout: 10))
        tapRow(products)
        let find = app.textFields["bugeye.find"]
        XCTAssertTrue(find.waitForExistence(timeout: 5))
        find.tap()
        find.typeText("price")
        find.typeText("\n")
        XCTAssertTrue(app.keyboards.firstMatch.exists, "Return should keep the keyboard up")

        app.swipeUp()
        XCTAssertTrue(app.keyboards.firstMatch.waitForNonExistence(timeout: 3), "Scrolling should dismiss it")

        find.tap()
        XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 3))
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.45)).tap()
        XCTAssertTrue(app.keyboards.firstMatch.waitForNonExistence(timeout: 3), "Tapping the body should dismiss it")
    }
}
