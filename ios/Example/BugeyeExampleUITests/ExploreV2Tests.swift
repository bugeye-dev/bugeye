import XCTest

// Walks the example app's screens and attaches a screenshot of each step.
// Run it with (add -derivedDataPath and the simulator you use):
//   TEST_RUNNER_BUGEYE_SHOTS_DIR=/tmp/shots xcodebuild test -project ios/Example/BugeyeExample.xcodeproj \
//     -scheme BugeyeExample -destination 'platform=iOS Simulator,name=iPhone 17 Pro' \
//     -only-testing:BugeyeExampleUITests/ExploreV2Tests CODE_SIGNING_ALLOWED=NO
// Without the variable the shots stay in the result bundle only. A pass means every tap landed.
final class ExploreV2Tests: ExampleUITestCase {
    private func seedTraffic() {
        app.buttons["GET /get"].tap()
        app.buttons["Error: 500"].tap()
        app.buttons["Redirect twice"].tap()
        Thread.sleep(forTimeInterval: 7)
    }

    private func openCard(_ id: String) {
        let card = app.buttons["bugeye.card.\(id)"]
        scrollTo(card)
        card.tap()
        Thread.sleep(forTimeInterval: 0.6)
    }

    private func closeBugeye() {
        if app.buttons["Close Bugeye"].exists { app.buttons["Close Bugeye"].tap() }
    }

    func testNetworkListAndDetail() {
        startShots("net")
        launch()
        seedTraffic()
        openBugeye()
        shot("hub")
        openCard("network")
        shot("list")
        let calls = app.buttons.matching(identifier: "bugeye.network.call")
        note("calls: \(calls.count)")
        tapRow(calls.firstMatch)
        shot("row-tap-opened")
        for index in 0..<min(calls.count, 0) { _ = index }
        let seg = app.segmentedControls.firstMatch
        note("segmented exists: \(seg.exists)")
        shot("detail-top")
        app.swipeUp()
        shot("detail-scrolled")
        back()
        // Status tones: 200, 302 and 500, each with its Response tab.
        for (index, name) in [(0, "200"), (1, "302"), (3, "500")] where index < calls.count {
            tapRow(calls.element(boundBy: index))
            shot("detail-\(name)")
            if app.buttons["Response"].exists {
                app.buttons["Response"].tap()
                shot("detail-\(name)-response")
                if app.buttons["Raw"].exists { app.buttons["Raw"].tap(); shot("detail-\(name)-raw") }
            }
            back()
        }
        // Search then scroll dismisses keyboard.
        // The search icon opens the field.
        app.buttons["bugeye.network.searchIcon"].tap()
        let search = app.textFields["bugeye.search"]
        type("httpbin", into: search)
        shot("search-typed")
        app.swipeUp()
        app.swipeDown()
        shot("search-after-scroll")
        note("keyboard shown after scroll: \(app.keyboards.count)")
        tapRow(calls.firstMatch)
        shot("search-row-tap")
        back()
        // Export HAR with a narrowing filter active; the menu is hidden while the search field is open.
        app.buttons["Cancel"].tap()
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Failed'")).firstMatch.tap()
        shot("filter-narrowed")
        app.buttons["bugeye.network.more"].tap()
        note("export exists: \(app.buttons["bugeye.network.exportHar"].waitForExistence(timeout: 2))")
        shot("export-menu-filtered")
        let filtered = app.buttons.matching(NSPredicate(format: "label CONTAINS 'filtered'")).firstMatch
        guard filtered.exists else { return XCTFail("No filtered export option") }
        filtered.tap()
        Thread.sleep(forTimeInterval: 2)
        shot("export-share-sheet")
        app.buttons["Close"].exists ? app.buttons["Close"].tap() : app.swipeDown(velocity: .fast)
        Thread.sleep(forTimeInterval: 1)
        shot("after-share-dismiss")
    }

    func testExportNoSearch() {
        startShots("har")
        launch()
        seedTraffic()
        openBugeye()
        openCard("network")
        app.buttons["bugeye.network.more"].tap()
        XCTAssertTrue(app.buttons["bugeye.network.exportHar"].waitForExistence(timeout: 2))
        app.buttons["bugeye.network.exportHar"].tap()
        Thread.sleep(forTimeInterval: 2)
        shot("direct-export")
        app.buttons["Close"].exists ? app.buttons["Close"].tap() : app.swipeDown(velocity: .fast)
        Thread.sleep(forTimeInterval: 1)
        shot("after-dismiss")
    }

    func testAccessibilityXL() {
        startShots("xl")
        launch(["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXL"])
        app.buttons["GET /get"].tap()
        app.buttons["Error: 500"].tap()
        Thread.sleep(forTimeInterval: 5)
        openBugeye()
        shot("hub")
        openCard("network")
        shot("list")
        let calls = app.buttons.matching(identifier: "bugeye.network.call")
        tapRow(calls.firstMatch)
        note("XL middle tap opened detail: \(app.buttons["Response"].exists)")
        if !app.buttons["Response"].exists {
            calls.firstMatch.tap()
            note(
                "XL direct tap opened detail: \(app.buttons["Response"].waitForExistence(timeout: 2))"
            )
        }
        shot("detail")
        app.swipeUp()
        shot("detail-scrolled")
        app.swipeUp()
        shot("detail-scrolled2")
        back(); back()
        openCard("mocks")
        shot("mocks-empty")
        tap("Add rule")
        shot("editor")
        app.swipeUp()
        shot("editor-scrolled")
        app.swipeUp()
        shot("editor-scrolled2")
        app.buttons["Cancel"].tap()
        Thread.sleep(forTimeInterval: 0.5)
        shot("editor-cancel-untouched")
    }

    func testMockEditorDefault() {
        startShots("mock")
        launch()
        app.buttons["GET /get"].tap()
        Thread.sleep(forTimeInterval: 3)
        openBugeye()
        openCard("mocks")
        shot("empty-list")
        tap("Add rule")
        shot("editor-default")
        app.buttons["Cancel"].tap()
        Thread.sleep(forTimeInterval: 0.7)
        shot("cancel-untouched")
        note("editor gone after untouched cancel: \(!app.buttons["Save"].exists)")
        tap("Add rule")
        let fields = app.textFields
        type("Edited rule", into: fields.element(boundBy: 0))
        shot("editor-edited")
        app.swipeDown(velocity: .fast)
        Thread.sleep(forTimeInterval: 0.8)
        shot("swipe-down-while-edited")
        note("editor still open after swipe-down: \(app.buttons["Save"].exists)")
        app.keyboards.buttons["return"].exists ? app.keyboards.buttons["return"].tap() : ()
        app.buttons["Cancel"].tap()
        Thread.sleep(forTimeInterval: 0.7)
        shot("cancel-edited-dialog")
        if app.buttons["Discard"].exists { app.buttons["Discard"].tap() }
        shot("after-discard")
        // Any-method rule from a captured call + body show more.
        back()
        openCard("network")
        tapRow(app.buttons["bugeye.network.call"].firstMatch)
        tap("Mock this call")
        shot("editor-from-call")
        app.swipeUp()
        shot("editor-from-call-scrolled")
        let more = app.buttons["Show more"]
        note("Show more exists: \(more.exists)")
        if more.exists { more.tap(); shot("body-expanded") }
        app.swipeUp()
        shot("editor-from-call-bottom")
    }

    func testMockMethodAnyAndMenus() {
        startShots("mockany")
        launch(["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXL"])
        openBugeye()
        openCard("mocks")
        tap("Add rule")
        let fields = app.textFields
        type("Any rule", into: fields.element(boundBy: 0))
        app.keyboards.buttons["return"].exists ? app.keyboards.buttons["return"].tap() : ()
        shot("editor-xl")
        for label in ["Method", "URL match", "Action"] {
            let el = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", label)).firstMatch
            note("\(label) control exists: \(el.exists)")
        }
        app.swipeUp()
        shot("editor-xl-scrolled")
        let method = app.buttons.matching(
            NSPredicate(format: "label BEGINSWITH 'Method' OR label BEGINSWITH 'GET' OR label BEGINSWITH 'Any'")
        ).firstMatch
        if method.exists { method.tap(); shot("method-menu"); app.swipeDown() }
        print("TREE-XL-EDITOR", app.debugDescription)
    }

    func testMockAnyMethodList() {
        startShots("anym")
        launch()
        openBugeye()
        openCard("mocks")
        tap("Add rule")
        type("Any method rule", into: app.textFields.element(boundBy: 0))
        app.textFields.element(boundBy: 1).tap()
        app.textFields.element(boundBy: 1).typeText("httpbin.org/anything")
        shot("editor-filled")
        // Switch method to Any if a control exists
        print("TREE-EDITOR-DEFAULT", app.debugDescription)
        tap("Save")
        shot("list-with-rule")
    }

    func testPerformance() {
        startShots("perf")
        launch()
        openBugeye()
        shot("hub-fresh")
        closeBugeye()
        app.buttons["Freeze the main thread for 3 s"].tap()
        Thread.sleep(forTimeInterval: 6)
        openBugeye()
        shot("hub-after-freeze")
        openCard("performance")
        shot("performance")
        app.swipeUp()
        shot("performance-2")
        app.swipeUp()
        shot("performance-3")
        let freeze = app.buttons.matching(
            NSPredicate(format: "label CONTAINS[c] 'freeze' OR label CONTAINS[c] 'hang' OR label CONTAINS[c] 'main'")
        ).firstMatch
        note("freeze row: \(freeze.exists) \(freeze.label)")
        print("TREE-PERF", app.debugDescription)
        app.swipeDown(); app.swipeDown(); app.swipeDown()
    }

    func testPerformanceFreezeDetailAndBadgeClear() {
        startShots("perf2")
        launch()
        app.buttons["Freeze the main thread for 3 s"].tap()
        Thread.sleep(forTimeInterval: 6)
        openBugeye()
        shot("hub-badge")
        openCard("performance")
        let rows = app.buttons.matching(NSPredicate(format: "label CONTAINS 'Freeze in'"))
        note("freeze-ish rows: \(rows.count)")
        for i in 0..<rows.count { note("row \(i): \(rows.element(boundBy: i).label)") }
        scrollTo(rows.firstMatch)
        shot("before-tap")
        if rows.firstMatch.exists {
            tapRow(rows.firstMatch); shot("freeze-detail"); app.swipeUp(); shot("freeze-detail-2"); back()
        }
        back()
        shot("hub-after-visit")
    }

    func testLaunchAndConnectivity() {
        startShots("lc")
        launch()
        openBugeye()
        openCard("launch")
        shot("launch-1")
        back()
        app.terminate(); launch(terminate: false)
        openBugeye()
        openCard("launch")
        shot("launch-after-relaunch")
        app.swipeUp()
        shot("launch-after-relaunch-2")
        back()
        openCard("connectivity")
        shot("connectivity")
        print("TREE-CONN", app.debugDescription)
        let field = app.textFields.firstMatch
        if field.exists {
            field.tap()
            let tips = app.buttons["Continue"]
            if tips.waitForExistence(timeout: 1) { tips.tap() }
            field.press(forDuration: 1.0)
            if app.menuItems["Select All"].waitForExistence(timeout: 1) { app.menuItems["Select All"].tap() }
            field.typeText("httpbin.org")
            app.keyboards.buttons["return"].exists ? app.keyboards.buttons["return"].tap() : ()
        }
        shot("connectivity-host")
        tap("Run")
        Thread.sleep(forTimeInterval: 15)
        shot("connectivity-result")
        app.swipeUp()
        shot("connectivity-result-2")
    }

    func testWebTrail() {
        startShots("web")
        launch()
        app.swipeUp()
        app.buttons["Open a tracked web view"].tap()
        Thread.sleep(forTimeInterval: 8)
        shot("web-sheet")
        app.swipeDown(velocity: .fast)
        Thread.sleep(forTimeInterval: 1)
        openBugeye()
        openCard("webviews")
        shot("trail")
        let row = app.buttons.matching(NSPredicate(format: "label MATCHES '.*· [0-9]+ loads?$'")).firstMatch
        note("row label: \(row.label)")
        tapRow(row)
        shot("trail-detail")
        app.swipeUp()
        shot("trail-detail-2")
        app.swipeUp()
        shot("trail-detail-3")
    }

    func testShareSession() {
        startShots("share")
        launch()
        openBugeye()
        app.buttons["bugeye.shareSession"].tap()
        shot("share-fresh")
        app.swipeUp()
        shot("share-scrolled")
        app.buttons["Cancel"].exists ? app.buttons["Cancel"].tap() : ()
        shot("after-cancel")
    }

    func testShareSessionToggles() {
        startShots("share2")
        launch()
        openBugeye()
        app.buttons["bugeye.shareSession"].tap()
        shot("fresh")
        app.switches["bugeye.share.screenshot"].tap()
        app.switches["bugeye.share.secrets"].tap()
        shot("both-on")
        app.switches["bugeye.share.secrets"].tap()
        app.buttons["bugeye.share.go"].tap()
        Thread.sleep(forTimeInterval: 3)
        shot("share-sheet")
        app.buttons["Close"].exists ? app.buttons["Close"].tap() : app.swipeDown(velocity: .fast)
        Thread.sleep(forTimeInterval: 1)
        shot("after-share")
        if app.buttons["Cancel"].exists { app.buttons["Cancel"].tap() }
        Thread.sleep(forTimeInterval: 0.8)
        shot("hub-again")
        if app.buttons["bugeye.shareSession"].exists {
            app.buttons["bugeye.shareSession"].tap()
            shot("second-open-no-screenshot")
        }
    }

    func testRowEdgeTaps() {
        startShots("edge")
        launch()
        app.buttons["GET /get"].tap()
        Thread.sleep(forTimeInterval: 3)
        openBugeye()
        openCard("network")
        tapRow(app.buttons["bugeye.network.call"].firstMatch, dx: 0.85)
        note("default size, tap at 85%: detail opened = \(app.buttons["Response"].exists)")
        shot("default-85")
    }

    func testRowEdgeTapsXL() {
        startShots("edgexl")
        launch(["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXL"])
        app.buttons["GET /get"].tap()
        Thread.sleep(forTimeInterval: 3)
        openBugeye()
        openCard("network")
        shot("list")
        tapRow(app.buttons["bugeye.network.call"].firstMatch, dx: 0.85)
        note("XL, tap at 85%: detail opened = \(app.buttons["Response"].exists)")
        shot("xl-85")
    }

    func testListsRowTap() {
        startShots("lists")
        launch()
        app.buttons["Log event"].tap()
        app.buttons["Log error"].tap()
        app.buttons["Open a tracked web view"].exists ? () : app.swipeUp()
        openBugeye()
        openCard("logs")
        shot("analytics")
        let events = app.buttons.matching(identifier: "bugeye.analytics.event")
        note("events: \(events.count)")
        tapRow(events.firstMatch)
        shot("event-opened")
        back()
        tap("Crashes")
        shot("exceptions")
        let ex = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'SampleFailure'"))
            .firstMatch
        tapRow(ex)
        shot("exception-opened")
        back()
        back()
        openCard("liveEvents")
        // The example app sends no SDK events, so this shows the empty state.
        shot("live")
    }

    func testLandscape() {
        startShots("land")
        launch()
        app.buttons["GET /get"].tap()
        Thread.sleep(forTimeInterval: 3)
        openBugeye()
        XCUIDevice.shared.orientation = .landscapeLeft
        Thread.sleep(forTimeInterval: 1.5)
        shot("hub")
        app.swipeUp()
        shot("hub-scrolled")
        app.swipeDown()
        // The swipe is still settling; a tap now would land on the card that slid under it.
        Thread.sleep(forTimeInterval: 1.5)
        openCard("network")
        shot("network")
        tapRow(app.buttons["bugeye.network.call"].firstMatch)
        shot("detail")
        back(); back(); closeBugeye()
        shot("home")
        XCUIDevice.shared.orientation = .portrait
    }

    override func tearDown() {
        XCUIDevice.shared.orientation = .portrait
    }
}
