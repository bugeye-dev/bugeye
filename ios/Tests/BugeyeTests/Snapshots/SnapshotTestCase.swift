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

    private static let config = ViewImageConfig(
        safeArea: UIEdgeInsets(top: 47, left: 0, bottom: 34, right: 0),
        size: CGSize(width: 390, height: 844),
        traits: UITraitCollection(traitsFrom: [
            UITraitCollection(userInterfaceIdiom: .phone),
            UITraitCollection(userInterfaceStyle: .dark),
            UITraitCollection(displayScale: 3),
            UITraitCollection(horizontalSizeClass: .compact),
            UITraitCollection(verticalSizeClass: .regular),
            UITraitCollection(preferredContentSizeCategory: .large),
            UITraitCollection(layoutDirection: .leftToRight)
        ]))

    override func setUp() {
        super.setUp()
        // Times are formatted in the default zone, so pin it to UTC.
        zone = NSTimeZone.default
        NSTimeZone.default = TimeZone(identifier: "UTC")!
        XCTAssertEqual(Locale.current.identifier.prefix(2), "en", "Snapshots are recorded in an English locale.")
        XCTAssertTrue(BugeyeFont.isAvailable, "Snapshots need the bundled font.")
        // The accent comes from the resolver's fallback, not from any host app colour.
        BugeyeHub.config.accentOverride = nil
        BugeyeTheme.refreshAccent(
            keyWindow: nil, hostAccent: HostAccent(accentColorName: { nil }, namedColor: { _ in nil }))
        resetStores()
    }

    override func tearDown() {
        resetStores()
        NSTimeZone.default = zone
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
        let book = MockBook.shared
        book.delete(at: IndexSet(integersIn: 0..<book.rules.count))
        settle()
    }

    /// Hosts [view] in a dark navigation stack, the way the tools show their screens.
    func assertScreen<V: View>(
        _ view: V, named name: String, wrapped: Bool = true, file: StaticString = #filePath, line: UInt = #line
    ) {
        settle()
        let root: AnyView =
            wrapped
            ? AnyView(NavigationView { view }.navigationViewStyle(.stack)) : AnyView(view)
        let host = UIHostingController(rootView: root.environment(\.locale, Locale(identifier: "en_US")))
        host.overrideUserInterfaceStyle = .dark
        withSnapshotTesting(record: Self.recording ? .all : .never) {
            assertSnapshot(
                of: host,
                as: .wait(
                    for: 0.3,
                    on: .image(on: Self.config, precision: 1, perceptualPrecision: 0.98, size: Self.config.size)),
                named: "dark", file: file, testName: name, line: line)
        }
    }
}
