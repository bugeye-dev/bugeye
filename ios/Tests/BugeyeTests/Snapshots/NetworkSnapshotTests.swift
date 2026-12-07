import XCTest

@testable import Bugeye

final class NetworkSnapshotTests: SnapshotTestCase {
    func testNetworkList() {
        SnapshotFixtures.traffic().forEach { TrafficLog.shared.insert($0) }
        assertScreen(TrafficView(), named: "networkList", styles: [.light, .dark])
    }

    func testCallDetail() {
        let call = SnapshotFixtures.detailCall()
        TrafficLog.shared.insert(call)
        assertScreen(ExchangeDetailView(transactionId: call.id), named: "callDetail", styles: [.light, .dark])
    }

    func testInvalidJSONBody() {
        let call = SnapshotFixtures.invalidBodyCall()
        TrafficLog.shared.insert(call)
        assertScreen(
            ExchangeDetailView(transactionId: call.id), named: "callDetailInvalidJSON", styles: [.light, .dark])
    }

    func testFindInBody() {
        let call = SnapshotFixtures.orderCall()
        TrafficLog.shared.insert(call)
        assertScreen(
            ExchangeDetailView(transactionId: call.id, find: "id"), named: "callDetailFind", styles: [.light, .dark])
    }

    func testFailedCallDetail() {
        let call = SnapshotFixtures.traffic()[4]
        TrafficLog.shared.insert(call)
        assertScreen(ExchangeDetailView(transactionId: call.id), named: "callDetailFailed")
    }
}
