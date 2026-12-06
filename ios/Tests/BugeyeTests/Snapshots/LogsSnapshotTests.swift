import XCTest

@testable import Bugeye

final class LogsSnapshotTests: SnapshotTestCase {
    func testEvents() {
        GlobalProperties.shared.set(["app_version": .string("4.2.0"), "plan": .string("plus")])
        SnapshotFixtures.events().forEach { EventLog.shared.insert($0) }
        assertScreen(LogsHubView(), named: "events")
    }

    func testEventDetail() {
        assertScreen(EventDetailView(record: SnapshotFixtures.events()[2]), named: "eventDetail")
    }

    func testCrashes() {
        SnapshotFixtures.crashes().forEach { CrashLog.shared.record($0) }
        settle()
        assertScreen(CrashListView().bugeyeScreen(title: "Activity"), named: "crashes")
    }

    func testCrashDetail() {
        assertScreen(CrashDetailView(record: SnapshotFixtures.crashes()[0]), named: "crashDetail")
    }
}
