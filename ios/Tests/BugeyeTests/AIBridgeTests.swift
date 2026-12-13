import XCTest

@testable import Bugeye

final class AIBridgeTests: XCTestCase {
    override func tearDown() {
        AIBridge.connectedFor = 30
        super.tearDown()
    }

    private func started(_ rig: BridgeRig) -> UInt16 {
        rig.bridge.context.stores = BridgeHarness(test: self).stores
        return rig.start()
    }

    func testTheChipFollowsRequestsAndFadesOut() {
        AIBridge.connectedFor = 0.5
        let rig = BridgeRig(test: self)
        defer { rig.bridge.setEnabled(false) }
        let port = started(rig)
        XCTAssertNil(rig.bridge.connectedClient)
        XCTAssertEqual(rig.get(port, "/v1/info", client: "Claude Code")?.status, 200)
        drainMain()
        XCTAssertEqual(rig.bridge.connectedClient, "Claude Code")
        let gone = expectation(description: "chip gone")
        let watch = Timer.scheduledTimer(withTimeInterval: 0.05, repeats: true) { _ in
            if rig.bridge.connectedClient == nil { gone.fulfill() }
        }
        wait(for: [gone], timeout: 10)
        watch.invalidate()
    }

    func testAWrongTokenDoesNotLightTheChip() {
        let rig = BridgeRig(test: self)
        defer { rig.bridge.setEnabled(false) }
        let port = started(rig)
        XCTAssertEqual(rig.get(port, "/v1/info", token: "wrong", client: "Intruder")?.status, 401)
        drainMain()
        XCTAssertNil(rig.bridge.connectedClient)
    }

    func testTheFirstWriteRaisesOneQuestionAndAllowEndsTheWait() {
        let rig = BridgeRig(test: self)
        defer { rig.bridge.setEnabled(false) }
        let port = started(rig)
        rig.bridge.context.stores.flags.register([Flag(key: "dark", title: "Dark")])
        settle()
        let body = Data(#"{"enabled":true}"#.utf8)
        let first = rig.send(port, "PUT", "/v1/flags/dark", body: body, client: "Claude Code")
        XCTAssertEqual(first?.status, 403)
        XCTAssertEqual(first?.errorCode, "approval_required")
        drainMain()
        XCTAssertEqual(rig.bridge.pendingApproval, "Claude Code")
        XCTAssertEqual(BridgePrompt.message(for: "Claude Code"), "Allow Claude Code to change mock rules and flags?")

        rig.bridge.answerApproval(allow: true)
        XCTAssertNil(rig.bridge.pendingApproval)
        let second = rig.send(port, "PUT", "/v1/flags/dark", body: body, client: "Claude Code")
        XCTAssertEqual(second?.status, 200)
        XCTAssertEqual(
            rig.get(port, "/v1/audit", client: "Claude Code")?.json["items"].flatMap { $0 as? [Any] }?.count, 1)
    }

    func testDenyKeepsWritesRefused() {
        let rig = BridgeRig(test: self)
        defer { rig.bridge.setEnabled(false) }
        let port = started(rig)
        rig.bridge.context.stores.flags.register([Flag(key: "dark", title: "Dark")])
        settle()
        let body = Data(#"{"enabled":true}"#.utf8)
        _ = rig.send(port, "PUT", "/v1/flags/dark", body: body, client: "A")
        drainMain()
        rig.bridge.answerApproval(allow: false)
        XCTAssertEqual(rig.send(port, "PUT", "/v1/flags/dark", body: body, client: "A")?.status, 403)
        drainMain()
        XCTAssertNil(rig.bridge.pendingApproval, "no second question right after a no")
        XCTAssertFalse(rig.bridge.context.stores.flags.isEnabled("dark"))
    }

    func testTurningTheBridgeOffEndsApprovalsAndRevertAllWorksFromSettings() {
        let rig = BridgeRig(test: self)
        let port = started(rig)
        rig.bridge.context.stores.flags.register([Flag(key: "dark", title: "Dark")])
        settle()
        rig.bridge.context.approvals.approve()
        let body = Data(#"{"enabled":true}"#.utf8)
        XCTAssertEqual(rig.send(port, "PUT", "/v1/flags/dark", body: body, client: "A")?.status, 200)
        XCTAssertTrue(rig.bridge.context.stores.flags.isEnabled("dark"))
        rig.bridge.revertAll()
        XCTAssertFalse(rig.bridge.context.stores.flags.isEnabled("dark"))
        rig.bridge.setEnabled(false)
        XCTAssertFalse(rig.bridge.context.approvals.isApproved)
        rig.bridge.setEnabled(true)
        XCTAssertFalse(rig.bridge.context.approvals.isApproved, "approval does not outlive an off switch")
        rig.bridge.setEnabled(false)
    }

    func testRegeneratingTheTokenLocksOutTheOldOne() {
        let rig = BridgeRig(test: self)
        defer { rig.bridge.setEnabled(false) }
        let port = started(rig)
        let old = rig.token
        rig.bridge.context.approvals.approve()
        rig.bridge.regenerateToken()
        XCTAssertEqual(rig.get(port, "/v1/info", token: old)?.status, 401)
        XCTAssertEqual(rig.get(port, "/v1/info")?.status, 200)
        XCTAssertFalse(rig.bridge.context.approvals.isApproved)
    }

    func testRegeneratingTheTokenCancelsTheOpenQuestion() {
        let rig = BridgeRig(test: self)
        defer { rig.bridge.setEnabled(false) }
        let port = started(rig)
        rig.bridge.context.stores.flags.register([Flag(key: "dark", title: "Dark")])
        settle()
        _ = rig.send(port, "PUT", "/v1/flags/dark", body: Data(#"{"enabled":true}"#.utf8), client: "Claude Code")
        drainMain()
        XCTAssertEqual(rig.bridge.pendingApproval, "Claude Code")
        rig.bridge.regenerateToken()
        XCTAssertNil(rig.bridge.pendingApproval)
    }
}
