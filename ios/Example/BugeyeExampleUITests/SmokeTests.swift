import XCTest

final class SmokeTests: ExampleUITestCase {
    func testOpenNetworkListAndDetail() {
        launch()
        app.buttons["GET /get"].tap()
        openBugeye()
        app.buttons["bugeye.card.network"].tap()
        let call = app.buttons["bugeye.network.call"].firstMatch
        XCTAssertTrue(call.waitForExistence(timeout: 30), "no captured call appeared")
        // The middle of a row does nothing today, so tap near the left edge.
        tapRow(call)
        XCTAssertTrue(app.segmentedControls.buttons["Response"].waitForExistence(timeout: 5))
        back()
        XCTAssertTrue(app.buttons["bugeye.network.call"].firstMatch.waitForExistence(timeout: 5))
        back()
        XCTAssertTrue(app.buttons["bugeye.card.network"].waitForExistence(timeout: 5))
    }
}
