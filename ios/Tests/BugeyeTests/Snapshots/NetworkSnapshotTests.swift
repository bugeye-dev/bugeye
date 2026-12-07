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

    func testLongHeaderNamesBreakAfterHyphens() {
        let call = SnapshotFixtures.longHeadersCall()
        TrafficLog.shared.insert(call)
        // Large text, so the longest names need more than one line.
        assertScreen(
            ExchangeDetailView(transactionId: call.id).environment(\.dynamicTypeSize, .xxxLarge),
            named: "callDetailLongHeaders")
    }

    func testCallDetailAtTheLargestTextSize() {
        let call = SnapshotFixtures.detailCall()
        TrafficLog.shared.insert(call)
        assertScreen(
            ExchangeDetailView(transactionId: call.id).environment(\.dynamicTypeSize, .accessibility5),
            named: "callDetailAX5", height: 2200)
    }

    func testFailedCallDetail() {
        let call = SnapshotFixtures.traffic()[4]
        TrafficLog.shared.insert(call)
        assertScreen(ExchangeDetailView(transactionId: call.id), named: "callDetailFailed")
    }
}
