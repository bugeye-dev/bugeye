import UIKit
import XCTest

@testable import Bugeye

final class AppearanceTests: XCTestCase {
    private var suiteName = ""
    private var defaults: UserDefaults!

    override func setUp() {
        super.setUp()
        suiteName = "appearance.tests.\(UUID().uuidString)"
        defaults = UserDefaults(suiteName: suiteName)!
    }

    override func tearDown() {
        defaults.removePersistentDomain(forName: suiteName)
        super.tearDown()
    }

    func testBugeyeOpensLightUnlessTheAppOptsIn() {
        XCTAssertEqual(BugeyeConfig().appearance, .light)
        XCTAssertEqual(Appearance.style(chosen: .auto, configured: BugeyeConfig().appearance, host: .dark), .light)
    }

    func testTheSavedChoiceBeatsTheConfigAndTheHost() {
        XCTAssertEqual(Appearance.style(chosen: .dark, configured: .light, host: .light), .dark)
        XCTAssertEqual(Appearance.style(chosen: .light, configured: .dark, host: .dark), .light)
    }

    func testTheConfigBeatsTheHostWhenNothingIsSaved() {
        XCTAssertEqual(Appearance.style(chosen: .auto, configured: .light, host: .dark), .light)
        XCTAssertEqual(Appearance.style(chosen: .auto, configured: .dark, host: .light), .dark)
    }

    func testAutoFollowsTheHost() {
        XCTAssertEqual(Appearance.style(chosen: .auto, configured: .auto, host: .light), .light)
        XCTAssertEqual(Appearance.style(chosen: .auto, configured: .auto, host: .unspecified), .unspecified)
    }

    func testAutoHonoursTheHostWindowThenItsRootThenInfoPlist() {
        let window = UIWindow(frame: .zero)
        window.rootViewController = UIViewController()
        let plist: [String: Any] = ["UIUserInterfaceStyle": "Dark"]
        XCTAssertEqual(Appearance.hostStyle(window: window, infoPlist: plist), .dark)
        window.rootViewController?.overrideUserInterfaceStyle = .light
        XCTAssertEqual(Appearance.hostStyle(window: window, infoPlist: plist), .light)
        window.overrideUserInterfaceStyle = .dark
        XCTAssertEqual(Appearance.hostStyle(window: window, infoPlist: plist), .dark)
        XCTAssertEqual(Appearance.hostStyle(window: nil, infoPlist: ["UIUserInterfaceStyle": "Light"]), .light)
        XCTAssertEqual(Appearance.hostStyle(window: nil, infoPlist: [:]), .unspecified)
    }

    func testTheChoiceIsSavedInBugeyesOwnSuite() {
        let store = AppearanceStore(defaults: defaults)
        XCTAssertEqual(store.chosen, .auto)
        store.choose(.dark)
        XCTAssertEqual(defaults.string(forKey: AppearanceStore.key), "dark")
        XCTAssertEqual(AppearanceStore(defaults: defaults).chosen, .dark)
        store.choose(.auto)
        XCTAssertNil(defaults.object(forKey: AppearanceStore.key))
        XCTAssertEqual(AppearanceStore(defaults: defaults).chosen, .auto)
    }
}
