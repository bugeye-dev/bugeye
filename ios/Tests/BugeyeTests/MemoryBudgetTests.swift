import XCTest
@testable import Bugeye

/// F4: bounded memory. The traffic log and every free-text field have hard limits.
final class MemoryBudgetTests: XCTestCase {

    private func exchange(_ path: String, requestBytes: Int = 0, responseBytes: Int = 0) -> HttpExchange {
        var call = HttpExchange(request: URLRequest(url: URL(string: "https://x.test/\(path)")!),
                                requestBody: requestBytes == 0 ? .absent
                                    : .captured(text: String(repeating: "a", count: requestBytes), bytes: requestBytes))
        if responseBytes > 0 {
            call.state = .completed
            call.responseBody = .captured(text: String(repeating: "b", count: responseBytes), bytes: responseBytes)
        }
        return call
    }

    private func drain() { settle() }

    func testTheOldestExchangesGoFirstWhenTheByteBudgetIsExceeded() {
        let log = TrafficLog(capacity: 500, byteBudget: 1_000)
        log.insert(exchange("one", responseBytes: 400))
        log.insert(exchange("two", requestBytes: 100, responseBytes: 300))
        drain()
        XCTAssertEqual(log.transactions.count, 2)
        XCTAssertEqual(log.heldBytes, 800)

        log.insert(exchange("three", responseBytes: 400))
        drain()
        XCTAssertEqual(log.transactions.map(\.path), ["/three", "/two"], "'one' was the oldest")
        XCTAssertEqual(log.heldBytes, 800)
    }

    func testAnUpdateThatGrowsABodyCanEvictOlderCalls() {
        let log = TrafficLog(capacity: 500, byteBudget: 1_000)
        log.insert(exchange("old", responseBytes: 600))
        var pending = exchange("new")
        log.insert(pending)
        drain()
        XCTAssertEqual(log.transactions.count, 2)

        pending.state = .completed
        pending.responseBody = .captured(text: String(repeating: "c", count: 700), bytes: 700)
        log.update(pending)
        drain()
        XCTAssertEqual(log.transactions.map(\.path), ["/new"])
        XCTAssertEqual(log.heldBytes, 700)
    }

    func testTheCountCapStillApplies() {
        let log = TrafficLog(capacity: 3, byteBudget: 1_000_000)
        for index in 1...5 { log.insert(exchange("c\(index)")) }
        drain()
        XCTAssertEqual(log.transactions.map(\.path), ["/c5", "/c4", "/c3"])
    }

    func testTheDefaultsAre500CallsAnd32MiB() {
        XCTAssertEqual(TrafficLog.capacity, 500)
        XCTAssertEqual(TrafficLog.byteBudget, 32 * 1024 * 1024)
    }

    func testClearResetsTheByteCount() {
        let log = TrafficLog(capacity: 10, byteBudget: 1_000)
        log.insert(exchange("a", responseBytes: 100))
        drain()
        log.clear()
        drain()
        XCTAssertEqual(log.heldBytes, 0)
        XCTAssertTrue(log.transactions.isEmpty)
    }

    // MARK: - Field caps

    func testATruncatedFieldEndsWithTheMarkerAndFitsTheLimit() {
        let text = String(repeating: "é", count: 100)   // 2 bytes each
        let cut = FieldCap.truncate(text, toBytes: 51)
        XCTAssertTrue(cut.hasSuffix(" …[truncated]"))
        XCTAssertLessThanOrEqual(cut.utf8.count, 51)
        XCTAssertEqual(FieldCap.truncate("short", toBytes: 51), "short")
    }

    func testCrashMessagesAndStackTracesAreCappedAt64KiB() {
        let big = String(repeating: "x", count: 200_000)
        let entry = CrashEntry(kind: .handledError, type: "T", message: big, stackTrace: big, threadName: nil,
                               timestamp: Date()).capped()
        XCTAssertLessThanOrEqual(entry.message?.utf8.count ?? 0, 64 * 1024)
        XCTAssertLessThanOrEqual(entry.stackTrace?.utf8.count ?? 0, 64 * 1024)
        XCTAssertTrue(entry.message?.hasSuffix(" …[truncated]") == true)
    }

    func testTheCrashLogCapsOnTheWayInAndOnDisk() throws {
        let url = makeTempDirectory().appendingPathComponent("crashes.jsonl")
        let log = CrashLog(fileURL: url)
        log.record(CrashEntry(kind: .handledError, type: "T", message: String(repeating: "m", count: 300_000),
                              stackTrace: nil, threadName: nil, timestamp: Date()))
        settle()
        XCTAssertLessThanOrEqual(log.records.first?.message?.utf8.count ?? 0, 64 * 1024)
        XCTAssertLessThan(try Data(contentsOf: url).count, 80 * 1024)
    }

    func testStorageValuesAreCappedAt32KiB() throws {
        let url = makeTempDirectory().appendingPathComponent("web-trail.json")
        let trail = WebTrail(fileURL: url)
        let id = trail.startSession(requestedURL: URL(string: "https://a.test")!, authToken: nil)
        trail.storage(.set, key: "blob", value: String(repeating: "v", count: 100_000), for: id)
        settle()
        let value = try XCTUnwrap(trail.sessions.first?.localStorage.first?.value)
        XCTAssertLessThanOrEqual(value.utf8.count, 32 * 1024)
        XCTAssertTrue(value.hasSuffix(" …[truncated]"))
    }

    private func size(_ map: [String: EventValue]) -> Int {
        map.reduce(0) { total, pair in
            guard case .string(let text) = pair.value else { return total + pair.key.utf8.count }
            return total + pair.key.utf8.count + text.utf8.count
        }
    }

    func testEventPropertyMapsAreCappedAt64KiBInTotal() {
        let properties = Dictionary(uniqueKeysWithValues: (0..<10).map { ("key\($0)", String(repeating: "p", count: 20_000)) })
        let capped = EventValue.properties(from: properties)
        XCTAssertLessThanOrEqual(size(capped), 64 * 1024)
        XCTAssertTrue(capped.values.contains { $0 == .string(String(repeating: "p", count: 20_000)) })
        XCTAssertTrue(capped.values.contains { if case .string(let text) = $0 { return text.hasSuffix(" …[truncated]") } else { return false } })

        Bugeye.logEvent("big", properties: properties)
        settle()
        let logged = EventLog.shared.records.first { $0.name == "big" }
        XCTAssertLessThanOrEqual(logged.map { size($0.properties) } ?? .max, 64 * 1024)
        EventLog.shared.clear()
    }

    func testStringLeavesInsideNestedValuesAreCappedToo() {
        let capped = EventValue.properties(from: ["deep": ["list": [String(repeating: "x", count: 100_000)]]])
        guard case .object(let inner)? = capped["deep"], case .array(let items)? = inner["list"],
              case .string(let text)? = items.first else { return XCTFail("shape changed") }
        XCTAssertLessThanOrEqual(text.utf8.count, 64 * 1024)
        XCTAssertTrue(text.hasSuffix(" …[truncated]"))
    }

    func testSmallMapsAreUntouched() {
        XCTAssertEqual(EventValue.properties(from: ["a": "1"]), ["a": .string("1")])
    }
}
