import XCTest
@testable import Bugeye

final class SdkEventLogTests: XCTestCase {

    private func event(sdk: String, name: String, properties: [SdkEvent.Property] = [],
                       automatic: Bool = false) -> SdkEvent {
        SdkEvent(sdk: sdk, name: name, timestamp: Date(), distinctId: "42", uuid: "u-1",
                 isAutomatic: automatic, properties: properties)
    }

    func testStoreKeepsEachSDKSeparateAndCapped() {
        let log = SdkEventLog()
        log.insert(event(sdk: "Alpha", name: "a"))
        for index in 1...(SdkEventLog.capacityPerSDK + 5) {
            log.insert(event(sdk: "Beta", name: "b\(index)"))
        }
        let drained = expectation(description: "main queue drained")
        DispatchQueue.main.async { drained.fulfill() }
        wait(for: [drained], timeout: 2)

        XCTAssertEqual(log.records(for: "Alpha").count, 1, "a flood from one SDK must not evict another's events")
        XCTAssertEqual(log.records(for: "Beta").count, SdkEventLog.capacityPerSDK)
        XCTAssertEqual(log.records(for: "Beta").first?.name, "b\(SdkEventLog.capacityPerSDK + 5)")
        XCTAssertEqual(log.sdks, ["Alpha", "Beta"])
    }

    func testCopyJSONIsTheFinalPropertyMap() throws {
        let sdkEvent = event(sdk: "Alpha", name: "x", properties: [
            .init(key: "a", value: "1", group: "Event properties"),
            .init(key: "b", value: "2", group: "Global properties")])
        let json = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(sdkEvent.json.utf8)) as? [String: Any])
        XCTAssertEqual(json["properties"] as? [String: String], ["a": "1", "b": "2"])
        XCTAssertEqual(json["distinct_id"] as? String, "42")
        XCTAssertEqual(sdkEvent.groups, ["Event properties", "Global properties"])
        XCTAssertEqual(sdkEvent.properties(in: "Global properties").map(\.key), ["b"])
    }

    func testSearchMatchesNamesKeysAndValues() {
        let sdkEvent = event(sdk: "Alpha", name: "Checkout", properties: [.init(key: "plan", value: "gold", group: "g")])
        XCTAssertTrue(sdkEvent.matches(query: "check"))
        XCTAssertTrue(sdkEvent.matches(query: "PLAN"))
        XCTAssertTrue(sdkEvent.matches(query: "gold"))
        XCTAssertFalse(sdkEvent.matches(query: "silver"))
    }

    func testFacadeFlattensPropertiesIntoGroups() {
        let before = SdkEventLog.shared.records(for: "TestSDK").count
        Bugeye.logSdkEvent(sdk: "TestSDK", name: "n", properties: ["Event": ["k": 3], "Global": ["g": true]])
        let drained = expectation(description: "main queue drained")
        DispatchQueue.main.async { drained.fulfill() }
        wait(for: [drained], timeout: 2)
        let latest = SdkEventLog.shared.records(for: "TestSDK").first
        XCTAssertEqual(SdkEventLog.shared.records(for: "TestSDK").count, before + 1)
        XCTAssertEqual(latest?.properties(in: "Event").first?.value, "3")
        XCTAssertEqual(latest?.properties(in: "Global").first?.value, "true")
    }
}
