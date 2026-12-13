import SnapshotTesting
import SwiftUI
import UIKit
import XCTest

@testable import Bugeye

/// Renders a Bugeye screen at a fixed phone size and compares it with the committed image.
///
/// Baselines sit in `Snapshots/__Snapshots__`. Record them with `SNAPSHOT_RECORD=1`, see CONTRIBUTING.md.
class SnapshotTestCase: XCTestCase {
    private var zone = NSTimeZone.default

    private static let recording = ProcessInfo.processInfo.environment["SNAPSHOT_RECORD"] == "1"

    private static func config(_ style: UIUserInterfaceStyle, height: CGFloat) -> ViewImageConfig {
        ViewImageConfig(
            safeArea: UIEdgeInsets(top: 47, left: 0, bottom: 34, right: 0),
            size: CGSize(width: 390, height: height),
            traits: UITraitCollection(traitsFrom: [
                UITraitCollection(userInterfaceIdiom: .phone),
                UITraitCollection(userInterfaceStyle: style),
                UITraitCollection(displayScale: 3),
                UITraitCollection(horizontalSizeClass: .compact),
                UITraitCollection(verticalSizeClass: .regular),
                UITraitCollection(preferredContentSizeCategory: .large),
                UITraitCollection(layoutDirection: .leftToRight)
            ]))
    }

    override func setUp() {
        super.setUp()
        Shimmer.fixedPhase = 0.45
        RootView.pinnedApp = SessionManifest.App(
            id: "com.example.fernway", name: "Fernway", version: "2.4.0", build: "512")
        RootView.pinnedIcon = SnapshotFixtures.appIcon()
        RootView.pinnedDevice = SessionManifest.Device(osVersion: "26.1", model: "iPhone18,2")
        // Times are formatted in the default zone, so pin it to UTC.
        zone = NSTimeZone.default
        NSTimeZone.default = TimeZone(identifier: "UTC")!
        XCTAssertEqual(Locale.current.identifier.prefix(2), "en", "Snapshots are recorded in an English locale.")
        XCTAssertTrue(BugeyeFont.isAvailable, "Snapshots need the bundled font.")
        XCTAssertTrue(BugeyeFont.isCodeAvailable, "Snapshots need the bundled code font.")
        // The accent comes from the resolver's fallback, not from any host app colour.
        EmptyState.animatesEntrance = false
        BugeyeHub.config.accentOverride = nil
        BugeyeTheme.refreshAccent(
            keyWindow: nil, hostAccent: HostAccent(accentColorName: { nil }, namedColor: { _ in nil }))
        resetStores()
    }

    override func tearDown() {
        resetStores()
        NSTimeZone.default = zone
        RootView.pinnedApp = nil
        RootView.pinnedIcon = nil
        RootView.pinnedDevice = nil
        super.tearDown()
    }

    private func resetStores() {
        TrafficLog.shared.clear()
        EventLog.shared.clear()
        GlobalProperties.shared.set([:])
        CrashLog.shared.clear()
        LaunchStats.shared.clear()
        WebTrail.shared.clear()
        SdkEventLog.shared.sdks.forEach { SdkEventLog.shared.clear($0) }
        BugeyeStorage.fileURL(HomeLayoutStore.fileName).map { try? FileManager.default.removeItem(at: $0) }
        let book = MockBook.shared
        book.delete(at: IndexSet(integersIn: 0..<book.rules.count))
        settle()
    }

    /// Hosts [view] in a navigation stack, the way the tools show their screens. Light is the default;
    /// pass `.dark` as well for the screens that keep a dark baseline. A taller `height` shows a whole page.
    func assertScreen<V: View>(
        _ view: V, named name: String, wrapped: Bool = true, styles: [UIUserInterfaceStyle] = [.light],
        height: CGFloat = 844, precision: Float = 1, file: StaticString = #filePath, line: UInt = #line
    ) {
        settle()
        for style in styles {
            let root: AnyView =
                wrapped ? AnyView(NavigationStack { view }) : AnyView(view)
            let host = UIHostingController(rootView: root.environment(\.locale, Locale(identifier: "en_US")))
            host.overrideUserInterfaceStyle = style
            let config = Self.config(style, height: height)
            withSnapshotTesting(record: Self.recording ? .all : .never) {
                assertSnapshot(
                    of: host,
                    as: .wait(
                        for: 0.8,
                        on: .image(on: config, precision: precision, perceptualPrecision: 0.98, size: config.size)),
                    named: style == .dark ? "dark" : "light", file: file, testName: name, line: line)
            }
        }
    }
}
