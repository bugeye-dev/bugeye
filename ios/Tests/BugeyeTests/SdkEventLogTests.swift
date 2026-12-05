import XCTest
@testable import Bugeye

final class SdkEventLogTests: XCTestCase {

    private func event(
        sdk: String, name: String, properties: [String: EventValue] = [:],
        meta: [String: EventValue] = [:]
    ) -> EventEntry {
        EventEntry(name: name, source: sdk, timestamp: Date(), properties: properties, meta: meta)
    }

    func testStoreKeepsEachSDKSeparateAndCapped() {
        let log = SdkEventLog()
        log.insert(event(sdk: "Alpha", name: "a"))
        for index in 1...(SdkEventLog.capacityPerSDK + 5) {
            log.insert(event(sdk: "Beta", name: "b\(index)"))
        }
        drainMain()

        XCTAssertEqual(log.records(for: "Alpha").count, 1, "a flood from one SDK must not evict another's events")
        XCTAssertEqual(log.records(for: "Beta").count, SdkEventLog.capacityPerSDK)
        XCTAssertEqual(log.records(for: "Beta").first?.name, "b\(SdkEventLog.capacityPerSDK + 5)")
        XCTAssertEqual(log.sdks, ["Alpha", "Beta"])
    }

    func testCopyJSONCarriesSourceMetaAndTypedProperties() throws {
        let sdkEvent = event(
            sdk: "Alpha", name: "x", properties: ["a": 1, "b": true],
            meta: ["distinctId": "42", "isAutomatic": false])
        let json = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(sdkEvent.json.utf8)) as? [String: Any])
        XCTAssertEqual(json["source"] as? String, "Alpha")
        XCTAssertEqual(json["properties"] as? NSDictionary, ["a": 1, "b": true])
        XCTAssertEqual((json["meta"] as? [String: Any])?["distinctId"] as? String, "42")
        XCTAssertEqual((json["meta"] as? [String: Any])?["isAutomatic"] as? Bool, false)
    }

    func testSearchMatchesNamesKeysAndValues() {
        let sdkEvent = event(sdk: "Alpha", name: "Checkout", properties: ["plan": "gold"])
        XCTAssertTrue(sdkEvent.matches(query: "check"))
        XCTAssertTrue(sdkEvent.matches(query: "PLAN"))
        XCTAssertTrue(sdkEvent.matches(query: "gold"))
        XCTAssertFalse(sdkEvent.matches(query: "silver"))
    }

    func testAutomaticComesFromMeta() {
        XCTAssertTrue(event(sdk: "A", name: "n", meta: ["isAutomatic": true]).isAutomatic)
        XCTAssertFalse(event(sdk: "A", name: "n", meta: ["isAutomatic": false]).isAutomatic)
        XCTAssertFalse(event(sdk: "A", name: "n").isAutomatic)
    }

    func testLogEventWithAnSdkSourceGoesToTheLiveStore() {
        let before = SdkEventLog.shared.records(for: "TestSDK").count
        let appBefore = EventLog.shared.records.count
        Bugeye.logEvent(
            "n", properties: ["k": 3], source: "TestSDK",
            meta: ["distinctId": "u", "uuid": "id-1", "isAutomatic": true])
        drainMain()
        let latest = SdkEventLog.shared.records(for: "TestSDK").first
        XCTAssertEqual(SdkEventLog.shared.records(for: "TestSDK").count, before + 1)
        XCTAssertEqual(EventLog.shared.records.count, appBefore, "not an app event")
        XCTAssertEqual(latest?.properties, ["k": 3])
        XCTAssertEqual(latest?.meta, ["distinctId": "u", "uuid": "id-1", "isAutomatic": true])
    }

    func testLogEventRecordsCategoryAndDeliveries() {
        Bugeye.logEvent(
            "cat-event", properties: ["k": 1], category: "commerce",
            deliveries: [
                EventDelivery(
                    destination: "a", status: .sentWithChanges,
                    sentName: "Cat", sentProperties: ["k": 1, "extra": true])
            ])
        drainMain()
        let latest = EventLog.shared.records.first { $0.name == "cat-event" }
        XCTAssertEqual(latest?.category, "commerce")
        XCTAssertEqual(latest?.source, "app")
        XCTAssertEqual(latest?.deliveries.first?.sentName, "Cat")
        XCTAssertEqual(latest?.deliveries.first?.sentProperties, ["k": 1, "extra": true])
    }
}
