import XCTest

@testable import Bugeye

final class NetworkSnapshotTests: SnapshotTestCase {
    func testNetworkList() {
        SnapshotFixtures.traffic().forEach { TrafficLog.shared.insert($0) }
        assertScreen(TrafficView(), named: "networkList")
    }

    func testCallDetail() {
        let call = SnapshotFixtures.detailCall()
        TrafficLog.shared.insert(call)
        assertScreen(ExchangeDetailView(transactionId: call.id), named: "callDetail")
    }

    func testFailedCallDetail() {
        let call = SnapshotFixtures.traffic()[4]
        TrafficLog.shared.insert(call)
        assertScreen(ExchangeDetailView(transactionId: call.id), named: "callDetailFailed")
    }
}
