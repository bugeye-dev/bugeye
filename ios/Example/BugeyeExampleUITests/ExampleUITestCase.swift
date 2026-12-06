import XCTest

class ExampleUITestCase: XCTestCase {
    var app: XCUIApplication!
    private var step = 0
    private var prefix = ""
    private static let outputDirectory = "/Users/naitik/.cache/bugeye-work/qa/ios"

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
            note("MISSING: \(label)")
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

    func tapRow(_ row: XCUIElement) {
        row.coordinate(withNormalizedOffset: CGVector(dx: 0.1, dy: 0.5)).tap()
    }

    func back() {
        let button = app.buttons["BackButton"].firstMatch
        if button.waitForExistence(timeout: 3) { button.tap() }
        Thread.sleep(forTimeInterval: 0.7)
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
        let label = String(format: "%@-%02d-%@", prefix, step, name)
        let attachment = XCTAttachment(screenshot: image)
        attachment.name = label
        attachment.lifetime = .keepAlways
        add(attachment)
        try? FileManager.default.createDirectory(atPath: Self.outputDirectory, withIntermediateDirectories: true)
        try? image.pngRepresentation.write(to: URL(fileURLWithPath: "\(Self.outputDirectory)/\(label).png"))
    }

    func startShots(_ prefix: String) {
        self.prefix = prefix
        step = 0
    }

    func openBugeye() {
        scrollTo(app.buttons["Open Bugeye"])
        app.buttons["Open Bugeye"].tap()
        XCTAssertTrue(app.buttons["bugeye.card.network"].waitForExistence(timeout: 5), "Bugeye home did not open")
    }
}
