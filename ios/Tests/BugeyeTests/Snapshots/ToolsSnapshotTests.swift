import XCTest

@testable import Bugeye

final class ToolsSnapshotTests: SnapshotTestCase {
    func testHub() {
        TrafficLog.shared.insert(SnapshotFixtures.detailCall())
        MockBook.shared.append(SnapshotFixtures.rules())
        assertScreen(RootView(onClose: {}), named: "hub", wrapped: false, styles: [.light, .dark])
    }

    /// A moon while light, a sun while dark.
    func testAppearanceButton() {
        assertScreen(
            AppearanceButton().padding(Space.s16), named: "appearanceButton", wrapped: false, styles: [.light, .dark],
            height: 76)
    }

    func testLaunchStats() {
        SnapshotFixtures.launches(count: 8).forEach { LaunchStats.shared.add($0.0, durationMs: $0.1) }
        assertScreen(LaunchStatsView(), named: "launchStats")
    }

    func testConnectivityBeforeARun() {
        assertScreen(ConnectivityView(), named: "connectivity")
    }

    func testShareSession() {
        assertScreen(ShareSessionView(onDone: {}), named: "shareSession", wrapped: false)
    }
}
