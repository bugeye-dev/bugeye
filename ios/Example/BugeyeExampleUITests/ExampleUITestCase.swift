import XCTest

class ExampleUITestCase: XCTestCase {
    var app: XCUIApplication!
    private var step = 0
    private var prefix = ""
    /// Optional folder for PNG copies of every screenshot; nothing is written when it is unset.
    private static let outputDirectory = ProcessInfo.processInfo.environment["BUGEYE_SHOTS_DIR"]

    override func setUpWithError() throws {
        continueAfterFailure = false
        app = XCUIApplication()
    }

    func launch(_ arguments: [String] = [], terminate: Bool = true) {
        app.launchArguments = arguments
        if terminate, app.state != .notRunning { app.terminate() }
        app.launch()
    }

    @discardableResult
    func find(_ label: String, timeout: TimeInterval = 4) -> XCUIElement? {
        let predicate = NSPredicate(format: "label CONTAINS[c] %@ OR identifier == %@", label, label)
        let queries = [app.buttons, app.staticTexts, app.cells, app.switches, app.otherElements, app.textFields]
        let end = Date().addingTimeInterval(timeout)
        repeat {
            for query in queries {
                let match = query.matching(predicate).firstMatch
                if match.exists { return match }
            }
            Thread.sleep(forTimeInterval: 0.25)
        } while Date() < end
        return nil
    }

    @discardableResult
    func tap(_ label: String, timeout: TimeInterval = 4) -> Bool {
        guard let element = find(label, timeout: timeout) else {
            XCTFail("Missing: \(label)")
            return false
        }
        if !element.isHittable { app.swipeUp() }
        element.tap()
        return true
    }

    func scrollTo(_ element: XCUIElement, maxSwipes: Int = 6) {
        var swipes = 0
        while !element.isHittable, swipes < maxSwipes {
            app.swipeUp()
            swipes += 1
        }
    }

    func type(_ text: String, into field: XCUIElement) {
        field.tap()
        let tips = app.buttons["Continue"]
        if tips.waitForExistence(timeout: 1.5) { tips.tap() }
        field.typeText(text)
    }

    func back() {
        let button = app.buttons["bugeye.back"].firstMatch
        if button.waitForExistence(timeout: 3) { button.tap() }
        Thread.sleep(forTimeInterval: 0.7)
    }

    /// Taps the middle of a row, away from its text, to prove the whole row is hittable.
    func tapRow(_ row: XCUIElement, dx: CGFloat = 0.6) {
        if !row.waitForExistence(timeout: 4) { return XCTFail("Missing row \(row)") }
        row.coordinate(withNormalizedOffset: CGVector(dx: dx, dy: 0.5)).tap()
        Thread.sleep(forTimeInterval: 0.6)
    }

    func note(_ text: String) {
        print("QA-NOTE: \(text)")
        let attachment = XCTAttachment(string: text)
        attachment.lifetime = .keepAlways
        add(attachment)
    }

    func shot(_ name: String) {
        step += 1
        Thread.sleep(forTimeInterval: 0.6)
        let image = XCUIScreen.main.screenshot()
        let png = image.pngRepresentation
        let label = String(format: "%@-%02d-%@", prefix, step, name)
        let attachment = XCTAttachment(screenshot: image)
        attachment.name = label
        attachment.lifetime = .keepAlways
        add(attachment)
        guard let directory = Self.outputDirectory else { return }
        try? FileManager.default.createDirectory(atPath: directory, withIntermediateDirectories: true)
        try? png.write(to: URL(fileURLWithPath: "\(directory)/\(label).png"))
    }

    func startShots(_ prefix: String) {
        self.prefix = prefix
        step = 0
    }

    func openBugeye() {
        var swipes = 0
        while !app.buttons["Open Bugeye"].exists, swipes < 8 {
            app.swipeUp()
            swipes += 1
        }
        scrollTo(app.buttons["Open Bugeye"])
        app.buttons["Open Bugeye"].tap()
        XCTAssertTrue(app.buttons["bugeye.card.network"].waitForExistence(timeout: 5), "Bugeye home did not open")
    }
}
