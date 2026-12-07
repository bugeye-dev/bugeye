import XCTest
import UIKit
@testable import Bugeye

final class LauncherTests: XCTestCase {

    func testShakeIsIgnoredUntilInstalled() {
        var posted = 0
        let token = NotificationCenter.default.addObserver(forName: .bugeyeShakeDetected, object: nil, queue: nil) {
            _ in posted += 1
        }
        defer { NotificationCenter.default.removeObserver(token) }

        XCTAssertFalse(ShakeTrigger.notifyIfShake(.motionShake, isActive: false, openOnShake: true))
        XCTAssertEqual(posted, 0)
        XCTAssertTrue(ShakeTrigger.notifyIfShake(.motionShake, isActive: true, openOnShake: true))
        XCTAssertEqual(posted, 1)
    }

    func testShakeRespectsOpensOnShakeAndMotionType() {
        XCTAssertFalse(ShakeTrigger.notifyIfShake(.motionShake, isActive: true, openOnShake: false))
        XCTAssertFalse(ShakeTrigger.notifyIfShake(.none, isActive: true, openOnShake: true))
    }

    func testWindowOverrideIsInertWhenNotActive() {
        let was = ShakeTrigger.isActive
        ShakeTrigger.isActive = false
        defer { ShakeTrigger.isActive = was }
        var posted = 0
        let token = NotificationCenter.default.addObserver(forName: .bugeyeShakeDetected, object: nil, queue: nil) {
            _ in posted += 1
        }
        defer { NotificationCenter.default.removeObserver(token) }

        UIWindow(frame: .zero).motionEnded(.motionShake, with: nil)
        XCTAssertEqual(posted, 0)

        ShakeTrigger.isActive = true
        UIWindow(frame: .zero).motionEnded(.motionShake, with: nil)
        XCTAssertEqual(posted, 1)
        var config = BugeyeConfig()
        config.openOnShake = false
        BugeyeHub.config = config
        defer { BugeyeHub.config = BugeyeConfig() }
        UIWindow(frame: .zero).motionEnded(.motionShake, with: nil)
        XCTAssertEqual(posted, 1)
    }

    private func item(_ type: String, subtitle: String? = nil) -> UIApplicationShortcutItem {
        UIApplicationShortcutItem(
            type: type, localizedTitle: type, localizedSubtitle: subtitle, icon: nil, userInfo: nil)
    }

    func testQuickActionIsAppendedAfterAppItems() {
        let result = QuickActionTrigger.merged([item("a"), item("b")], adding: item("bugeye"))
        XCTAssertEqual(result.map(\.type), ["a", "b", "bugeye"])
    }

    func testQuickActionIsAddedToEmptyList() {
        XCTAssertEqual(QuickActionTrigger.merged([], adding: item("bugeye")).map(\.type), ["bugeye"])
    }

    func testQuickActionNeverPushesOutFourAppItems() {
        let mine = [item("a"), item("b"), item("c"), item("d")]
        XCTAssertEqual(QuickActionTrigger.merged(mine, adding: item("bugeye")).map(\.type), ["a", "b", "c", "d"])
    }

    func testQuickActionFitsWithThreeAppItems() {
        let result = QuickActionTrigger.merged([item("a"), item("b"), item("c")], adding: item("bugeye"))
        XCTAssertEqual(result.map(\.type), ["a", "b", "c", "bugeye"])
    }

    func testQuickActionIsNotDuplicatedAndKeepsPosition() {
        let existing = [item("a"), item("bugeye", subtitle: "old"), item("c"), item("d")]
        let result = QuickActionTrigger.merged(existing, adding: item("bugeye", subtitle: "new"))
        XCTAssertEqual(result.map(\.type), ["a", "bugeye", "c", "d"])
        XCTAssertEqual(result[1].localizedSubtitle, "new")
    }

    func testQuickActionRemovalKeepsTheAppsItemsInOrder() {
        let existing = [item("a"), item("bugeye"), item("c")]
        XCTAssertEqual(QuickActionTrigger.removed(existing, types: ["bugeye"]).map(\.type), ["a", "c"])
        XCTAssertEqual(QuickActionTrigger.removed([item("a"), item("b")], types: ["bugeye"]).map(\.type), ["a", "b"])
    }

    func testQuickActionIsOnByDefault() {
        XCTAssertTrue(BugeyeConfig().addQuickAction)
    }

    func testThereIsNoBadgeUntilTheHostSetsOne() {
        XCTAssertNil(BugeyeConfig().badgeText)
    }

    @MainActor
    func testQuickActionIgnoresItemsThatAreNotOurs() {
        XCTAssertFalse(Bugeye.handleQuickAction(item("com.example.compose")))
        XCTAssertFalse(QuickActionTrigger.handle(item("com.example.compose")))
    }

    func testResolverFallsBackToAppWindowWhenThereAreNoScenes() {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 100, height: 200))
        let host = PresentationHostResolver(scenes: { [] }, appWindow: { window }).resolve()
        guard case .window(let resolved)? = host else { return XCTFail("expected a window host") }
        XCTAssertTrue(resolved === window)
        XCTAssertEqual(host?.bounds, window.bounds)
        XCTAssertNil(host?.scene)
    }

    func testResolverReturnsNilWithNothingToAttachTo() {
        XCTAssertNil(PresentationHostResolver(scenes: { [] }, appWindow: { nil }).resolve())
    }

    func testHostMakesPlainWindowForNonSceneHost() {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 100, height: 200))
        let overlay = PresentationHost.window(window).makeWindow(BubbleWindow.self)
        XCTAssertEqual(overlay.frame, window.frame)
    }

    func testWorkRunsOnAppBecomingActiveWhenThereIsNoScene() {
        let center = NotificationCenter()
        var window: UIWindow?
        let resolver = PresentationHostResolver(scenes: { [] }, appWindow: { window })
        let presenter = OverlayPresenter(resolver: resolver, center: center)

        var received: [PresentationHost] = []
        presenter.onFirstActiveScene { received.append($0) }
        XCTAssertTrue(received.isEmpty)

        center.post(name: UIApplication.didBecomeActiveNotification, object: nil)  // no window yet
        XCTAssertTrue(received.isEmpty)

        window = UIWindow(frame: .zero)
        center.post(name: UIApplication.didBecomeActiveNotification, object: nil)
        center.post(name: UIApplication.didBecomeActiveNotification, object: nil)
        XCTAssertEqual(received.count, 1)
        guard case .window? = received.first else { return XCTFail("expected a window host") }
    }
}
