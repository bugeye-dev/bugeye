import XCTest

// The product video's tour, one test per beat, paced for people. docs/assets/video/record.sh films each
// beat: it passes TEST_RUNNER_DEMO_CUE_DIR, and the files there tell it when a beat starts and ends and
// where each tap landed. Without that folder the tests just walk the tour.
final class DemoTourTests: ExampleUITestCase {
    private static let cueDirectory = ProcessInfo.processInfo.environment["DEMO_CUE_DIR"]
    private var beat = ""

    // MARK: Beats

    func test1Open() {
        launchShop()
        Thread.sleep(forTimeInterval: 1.5)
        action("open")
        hold(1.4)
        touch(bubble)
        XCTAssertTrue(card("network").waitForExistence(timeout: 5))
        hold(2.2)
        cut()
    }

    func test2Network() {
        launchShop(feedAt: 6.4)
        Thread.sleep(forTimeInterval: 1.5)
        openTools()
        action("network")
        hold(0.6)
        touch(card("network"))
        hold(3.6)
        let products = call("/v1/products")
        XCTAssertTrue(products.waitForExistence(timeout: 5))
        touchRow(products)
        hold(2.2)
        let find = app.textFields["bugeye.find"]
        XCTAssertTrue(find.waitForExistence(timeout: 3))
        touch(find)
        hold(0.5)
        typeSlowly("price", into: find)
        hold(1.4)
        find.typeText("\n")
        hold(1.4)
        find.typeText("\n")
        hold(0.4)
        // The third match sits a third of the way down; tapping it puts the keyboard away.
        touch(at: CGVector(dx: 0.3, dy: 0.303))
        hold(1.6)
        cut()
    }

    func test3Mock() {
        launchShop()
        Thread.sleep(forTimeInterval: 1.5)
        app.buttons["demo.placeOrder"].tap()
        Thread.sleep(forTimeInterval: 1)
        openTools()
        card("network").tap()
        let checkout = call("/v1/checkout")
        XCTAssertTrue(checkout.waitForExistence(timeout: 5))
        tapRow(checkout)
        action("mock")
        hold(1.0)
        touch(app.buttons["Mock this call"])
        hold(1.2)
        drag(from: 0.78, to: 0.36)
        hold(0.8)
        let status = app.textFields.matching(NSPredicate(format: "value == '200'")).firstMatch
        XCTAssertTrue(status.waitForExistence(timeout: 3))
        touch(status)
        hold(0.5)
        for _ in 0..<3 {
            app.typeText(XCUIKeyboardKey.delete.rawValue)
            hold(0.12)
        }
        typeSlowly("500", into: app)
        hold(0.9)
        touch(app.buttons["bugeye.mock.save"])
        hold(1.4)
        // The edit cuts from here straight back to the shop.
        back()
        back()
        app.buttons["Close Bugeye"].tap()
        hold(1.2)
        touch(app.buttons["demo.placeOrder"])
        XCTAssertTrue(app.staticTexts["Payment failed · 500"].waitForExistence(timeout: 5))
        hold(2.0)
        cut()
    }

    /// Quick looks at the other tools; the edit keeps about a second and a half of each.
    func test4Montage() {
        launchShop()
        Thread.sleep(forTimeInterval: 1.5)
        openTools()
        action("montage")
        hold(0.6)
        touch(card("logs"))
        hold(0.9)
        let event = app.buttons.matching(
            NSPredicate(format: "identifier == 'bugeye.analytics.event' AND label CONTAINS 'add_to_cart'")
        ).firstMatch
        touchRow(event)
        hold(2.0)
        back()
        back()
        hold(0.5)
        touch(card("preferences"))
        hold(2.0)
        back()
        drag(from: 0.78, to: 0.4)
        hold(0.5)
        touch(card("flags"))
        hold(0.9)
        touch(app.switches["Express checkout"])
        hold(1.6)
        back()
        hold(0.5)
        touch(card("links"))
        hold(2.0)
        back()
        drag(from: 0.4, to: 0.78)
        hold(0.5)
        touch(card("network"))
        let products = call("/v1/products")
        XCTAssertTrue(products.waitForExistence(timeout: 5))
        touchRow(products)
        hold(0.8)
        touch(app.buttons["Mock this call"])
        hold(1.0)
        drag(from: 0.78, to: 0.36)
        hold(0.6)
        touch(app.buttons["Fail"])
        hold(0.8)
        touch(
            app.buttons.matching(
                NSPredicate(
                    format: "label == 'Error' OR label CONTAINS 'Connection lost' OR value == 'Connection lost'")
            ).firstMatch)
        hold(0.6)
        touch(app.buttons["Timeout"])
        hold(1.6)
        app.buttons["bugeye.mock.cancel"].tap()
        app.buttons["Discard"].tap()
        back()
        back()
        drag(from: 0.78, to: 0.4)
        hold(0.5)
        // Last, as the HUD it turns on stays over everything after it.
        touch(card("performance"))
        hold(1.4)
        touch(app.descendants(matching: .any)["bugeye.performance.hud"].firstMatch)
        hold(2.4)
        cut()
    }

    /// record.sh crashes the shop once before this runs; on its own the Crashes list is empty.
    func test5Crash() {
        launchShop()
        Thread.sleep(forTimeInterval: 1.5)
        openTools()
        action("crash")
        hold(0.6)
        touch(card("logs"))
        hold(0.8)
        touch(app.buttons["Crashes"])
        hold(0.8)
        let crash = app.buttons.matching(NSPredicate(format: "label CONTAINS 'NSInvalidArgumentException'")).firstMatch
        if crash.waitForExistence(timeout: 3) {
            touchRow(crash)
            hold(2.8)
        }
        cut()
    }

    func test6Share() {
        launchShop()
        Thread.sleep(forTimeInterval: 1.5)
        openTools()
        action("share")
        hold(0.6)
        touch(app.buttons["bugeye.shareSession"])
        hold(1.2)
        touch(app.switches["bugeye.share.screenshot"])
        hold(0.8)
        touch(app.buttons["bugeye.share.go"])
        hold(3.0)
        cut()
    }

    /// The tools in another host app's accent; record.sh photographs it in light and dark.
    func test7Theme() {
        let accent = ProcessInfo.processInfo.environment["DEMO_ACCENT"] ?? "8B5CF6"
        launchShop(["-demoAccent", accent])
        Thread.sleep(forTimeInterval: 1.5)
        openTools()
        action("theme")
        cut()
    }

    // MARK: Helpers

    private var bubble: XCUIElement { app.descendants(matching: .any)["Bubble"] }

    private func card(_ id: String) -> XCUIElement { app.buttons["bugeye.card.\(id)"] }

    private func call(_ path: String) -> XCUIElement {
        app.buttons.matching(
            NSPredicate(format: "identifier == 'bugeye.network.call' AND label CONTAINS %@", path)
        ).firstMatch
    }

    /// The shop's background traffic starts `feedAt` seconds after launch; only the network beat wants it.
    private func launchShop(_ extra: [String] = [], feedAt: Double = 600) {
        launch(["-demo", "-demoFeedAt", "\(feedAt)"] + extra)
    }

    private func openTools() {
        XCTAssertTrue(bubble.waitForExistence(timeout: 5), "No bubble")
        bubble.tap()
        XCTAssertTrue(card("network").waitForExistence(timeout: 5), "Bugeye did not open")
        Thread.sleep(forTimeInterval: 1)
    }

    private func hold(_ seconds: TimeInterval) { Thread.sleep(forTimeInterval: seconds) }

    /// Taps the middle of an element and notes where, so the video can draw the touch.
    private func touch(_ element: XCUIElement) {
        XCTAssertTrue(element.waitForExistence(timeout: 4), "Missing \(element)")
        let frame = element.frame
        log("tap \(frame.midX) \(frame.midY)")
        element.tap()
    }

    private func touch(at point: CGVector) {
        let window = app.windows.firstMatch.frame
        log("tap \(window.width * point.dx) \(window.height * point.dy)")
        app.coordinate(withNormalizedOffset: point).tap()
    }

    private func touchRow(_ row: XCUIElement) {
        let frame = row.frame
        log("tap \(frame.midX) \(frame.midY)")
        row.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
    }

    /// A slow, human scroll between two heights, as fractions of the screen.
    private func drag(from: CGFloat, to: CGFloat) {
        let window = app.windows.firstMatch.frame
        let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: from))
        let end = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: to))
        let speed: CGFloat = 520
        let seconds = Double((from - to) * window.height / speed)
        log(
            String(
                format: "drag %.1f %.1f %.1f %.1f %.3f", window.midX, from * window.height, window.midX,
                to * window.height, seconds + 0.3))
        start.press(
            forDuration: 0.15, thenDragTo: end, withVelocity: XCUIGestureVelocity(speed),
            thenHoldForDuration: 0.15)
    }

    private func typeSlowly(_ text: String, into field: XCUIElement) {
        for character in text {
            field.typeText(String(character))
            Thread.sleep(forTimeInterval: 0.16)
        }
    }

    /// Hands over to the recorder and waits until it is filming.
    private func action(_ name: String) {
        beat = name
        guard let directory = Self.cueDirectory else { return }
        FileManager.default.createFile(atPath: "\(directory)/\(name).ready", contents: nil)
        let go = "\(directory)/\(name).go"
        let end = Date().addingTimeInterval(60)
        while !FileManager.default.fileExists(atPath: go), Date() < end { Thread.sleep(forTimeInterval: 0.05) }
        log("start")
    }

    private func cut() {
        log("end")
        guard Self.cueDirectory != nil else { return }
        Thread.sleep(forTimeInterval: 1.5)
    }

    private func log(_ line: String) {
        guard let directory = Self.cueDirectory, !beat.isEmpty else { return }
        let path = "\(directory)/\(beat).log"
        let entry = String(format: "%.3f %@\n", Date().timeIntervalSince1970, line)
        if let handle = FileHandle(forWritingAtPath: path) {
            handle.seekToEndOfFile()
            handle.write(Data(entry.utf8))
            handle.closeFile()
        } else {
            FileManager.default.createFile(atPath: path, contents: Data(entry.utf8))
        }
    }
}
