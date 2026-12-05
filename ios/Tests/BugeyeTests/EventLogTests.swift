import XCTest
@testable import Bugeye

final class EventLogTests: XCTestCase {

    private func entry(_ name: String, kind: String = "event",
                       deliveries: [EventDelivery] = []) -> EventEntry {
        EventEntry(name: name, kind: kind, timestamp: Date(), properties: ["k": "v"], deliveries: deliveries)
    }

    private func drainMain() {
        let drained = expectation(description: "main queue drained")
        DispatchQueue.main.async { drained.fulfill() }
        wait(for: [drained], timeout: 2)
    }

    func testNewestFirstAndCapped() {
        let log = EventLog()
        for index in 1...(EventLog.capacity + 3) { log.insert(entry("e\(index)")) }
        drainMain()
        XCTAssertEqual(log.records.count, EventLog.capacity)
        XCTAssertEqual(log.records.first?.name, "e\(EventLog.capacity + 3)")
    }

    func testSearchMatchesNameKindAndDestination() {
        let delivery = EventDelivery(destination: "Warehouse", status: .notSent, droppedKeys: ["k"])
        let item = entry("Signup", kind: "screen", deliveries: [delivery])
        XCTAssertTrue(item.matches(query: "sign"))
        XCTAssertTrue(item.matches(query: "SCREEN"))
        XCTAssertTrue(item.matches(query: "warehouse"))
        XCTAssertFalse(item.matches(query: "other"))
        XCTAssertEqual(item.notDelivered.count, 1)
    }

    func testCopyJSONCarriesPropertiesAndDeliveries() throws {
        let delivery = EventDelivery(destination: "Warehouse", status: .sentWithChanges, notes: ["trimmed"], droppedKeys: ["x"])
        let json = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(entry("n", deliveries: [delivery]).json.utf8)) as? [String: Any])
        XCTAssertEqual(json["properties"] as? [String: String], ["k": "v"])
        let deliveries = try XCTUnwrap(json["deliveries"] as? [[String: Any]])
        XCTAssertEqual(deliveries.first?["status"] as? String, "sentWithChanges")
        XCTAssertEqual(deliveries.first?["droppedProperties"] as? [String], ["x"])
    }

    func testFacadeStoresValuesAsText() {
        Bugeye.logEvent("facade-event", properties: ["count": 3, "flag": true])
        drainMain()
        let latest = EventLog.shared.records.first { $0.name == "facade-event" }
        XCTAssertEqual(latest?.properties, ["count": "3", "flag": "true"])
    }

    func testGlobalPropertiesAreReported() {
        Bugeye.setGlobalProperties(["env": "debug", "build": 7])
        drainMain()
        XCTAssertEqual(GlobalProperties.shared.values, ["env": "debug", "build": "7"])
    }
}
