import XCTest
@testable import Bugeye

final class EventLogTests: XCTestCase {

    private func entry(
        _ name: String, category: String? = nil,
        deliveries: [EventDelivery] = []
    ) -> EventEntry {
        EventEntry(name: name, category: category, timestamp: Date(), properties: ["k": "v"], deliveries: deliveries)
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
        let item = entry("Signup", category: "screen", deliveries: [delivery])
        XCTAssertTrue(item.matches(query: "sign"))
        XCTAssertTrue(item.matches(query: "SCREEN"))
        XCTAssertTrue(item.matches(query: "warehouse"))
        XCTAssertFalse(item.matches(query: "other"))
        XCTAssertEqual(item.notDelivered.count, 1)
    }

    func testCopyJSONCarriesPropertiesAndDeliveries() throws {
        let delivery = EventDelivery(
            destination: "Warehouse", status: .sentWithChanges, droppedKeys: ["x"], notes: ["trimmed"])
        let json = try XCTUnwrap(
            JSONSerialization.jsonObject(with: Data(entry("n", deliveries: [delivery]).json.utf8)) as? [String: Any])
        XCTAssertEqual(json["properties"] as? [String: String], ["k": "v"])
        let deliveries = try XCTUnwrap(json["deliveries"] as? [[String: Any]])
        XCTAssertEqual(deliveries.first?["status"] as? String, "sentWithChanges")
        XCTAssertEqual(deliveries.first?["droppedKeys"] as? [String], ["x"])
    }

    func testFacadeKeepsValueTypes() {
        Bugeye.logEvent(
            "facade-event", properties: ["count": 3, "flag": true, "price": 1.5, "tags": ["a"], "none": NSNull()])
        drainMain()
        let latest = EventLog.shared.records.first { $0.name == "facade-event" }
        XCTAssertEqual(latest?.properties, ["count": 3, "flag": true, "price": 1.5, "tags": ["a"], "none": nil])
    }

    func testGlobalPropertiesAreReported() {
        Bugeye.setGlobalProperties(["env": "debug", "build": 7])
        drainMain()
        XCTAssertEqual(GlobalProperties.shared.values, ["env": "debug", "build": 7])
    }
}
