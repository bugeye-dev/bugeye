import XCTest

@testable import Bugeye

final class BridgeSnapshotTests: SnapshotTestCase {
    private func makeBridge() -> AIBridge {
        AIBridge(
            preferences: makeDefaults(), tokenFile: makeTempDirectory().appendingPathComponent("t"),
            auditFile: makeTempDirectory().appendingPathComponent("a.json"),
            loopbackOnly: true, ports: [0])
    }

    func testSettingsWithTheBridgeOff() {
        assertScreen(SettingsView(bridge: makeBridge()), named: "settingsBridgeOff", styles: [.light, .dark])
    }

    func testAIChangesList() {
        let bridge = makeBridge()
        let audit = bridge.audit
        audit.clock = { ExportFixtures.base }
        audit.record(
            client: "Claude Code", action: "flag.set", target: "new_checkout",
            detail: "New checkout: off to on", undo: .flag(key: "new_checkout", previous: nil))
        audit.record(
            client: "Claude Code", action: "mock.add", target: "id", detail: "Added \"Stub login\"",
            undo: .removeRule(UUID()))
        audit.record(
            client: "Cursor", action: "mock.disable", target: "id", detail: "Disabled \"Empty config\"",
            undo: .setEnabled(UUID(), true))
        audit.revertAll(in: bridge.context.stores)
        audit.record(
            client: "Claude Code", action: "mock.delete", target: "id", detail: "Deleted \"Feed\"",
            undo: .removeRule(UUID()))
        assertScreen(AIChangesView(bridge: bridge), named: "aiChanges", styles: [.light, .dark])
    }

    func testAIChangesEmpty() {
        assertScreen(AIChangesView(bridge: makeBridge()), named: "aiChangesEmpty")
    }
}
