import XCTest

@testable import Bugeye

final class ToolsSnapshotTests: SnapshotTestCase {
    func testHub() {
        TrafficLog.shared.insert(SnapshotFixtures.detailCall())
        MockBook.shared.append(SnapshotFixtures.rules())
        assertScreen(RootView(onClose: {}), named: "hub", wrapped: false)
    }

    func testLaunchStats() {
        SnapshotFixtures.launches(count: 8).forEach { LaunchStats.shared.add($0.0, durationMs: $0.1) }
        assertScreen(LaunchStatsView(), named: "launchStats")
    }

    func testConnectivityBeforeARun() {
        assertScreen(ConnectivityView().bugeyeScreen(title: "Connectivity"), named: "connectivity")
    }

    func testShareSession() {
        assertScreen(ShareSessionView(onDone: {}), named: "shareSession", wrapped: false)
    }
}
