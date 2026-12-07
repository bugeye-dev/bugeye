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

    func testHubWithoutAnIcon() {
        RootView.pinnedIcon = nil
        assertScreen(RootView(onClose: {}), named: "hubNoIcon", wrapped: false)
    }

    func testHubAtTheLargestText() {
        RootView.pinnedApp = SessionManifest.App(
            id: "com.example.fernway.fieldnotes.teams.debug", name: "Fernway Field Notes for Teams",
            version: "2.4.0", build: "512")
        assertScreen(
            RootView(onClose: {}).environment(\.dynamicTypeSize, .accessibility5), named: "hubLargestText",
            wrapped: false)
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
