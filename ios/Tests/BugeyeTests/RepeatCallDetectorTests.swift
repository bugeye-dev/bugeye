import XCTest
@testable import Bugeye

/// Duplicate / burst detection must count exactly, or the
/// two platforms will disagree about whether a screen double-loads.
final class RepeatCallDetectorTests: XCTestCase {

    private let base = Date(timeIntervalSince1970: 1_800_000_000)

    private func call(_ method: String = "GET",
                      _ url: String,
                      at offset: TimeInterval,
                      redirectHop: Bool = false) -> HttpExchange {
        var request = URLRequest(url: URL(string: url)!)
        request.httpMethod = method
        var transaction = HttpExchange(request: request, requestBody: .absent,
                                                  startedAt: base.addingTimeInterval(offset))
        transaction.isRedirectHop = redirectHop
        return transaction
    }

    func testKeyIgnoresHostButKeepsQuery() {
        let stagingCall = call("GET", "https://api.example.test/api/v1/items?page=1", at: 0)
        let prodCall = call("GET", "https://staging.example.test/api/v1/items?page=1", at: 0)
        XCTAssertEqual(RepeatCallDetector.key(for: stagingCall), "GET /api/v1/items?page=1")
        XCTAssertEqual(RepeatCallDetector.key(for: stagingCall), RepeatCallDetector.key(for: prodCall))
    }

    func testSingleCallsAreNotDuplicates() {
        let groups = RepeatCallDetector.groups(in: [
            call("GET", "https://x.test/a", at: 0),
            call("GET", "https://x.test/b", at: 0.1),
            call("POST", "https://x.test/a", at: 0.2)
        ])
        XCTAssertTrue(groups.isEmpty)
    }

    func testDifferentQueryIsNotADuplicate() {
        let groups = RepeatCallDetector.groups(in: [
            call("GET", "https://x.test/list?page=1", at: 0),
            call("GET", "https://x.test/list?page=2", at: 0.1)
        ])
        XCTAssertTrue(groups.isEmpty)
    }

    func testCallsFurtherApartThanTheWindowAreDuplicatesButNotABurst() {
        let groups = RepeatCallDetector.groups(in: [
            call("GET", "https://x.test/config", at: 0),
            call("GET", "https://x.test/config", at: 5)
        ])
        XCTAssertEqual(groups.count, 1)
        XCTAssertEqual(groups.first?.calls.count, 2)
        XCTAssertEqual(groups.first?.isBurst, false)
    }

    func testBurstWindowIsInclusive() {
        let groups = RepeatCallDetector.groups(in: [
            call("GET", "https://x.test/config", at: 0),
            call("GET", "https://x.test/config", at: 1.0)
        ])
        XCTAssertEqual(groups.first?.isBurst, true)
    }

    func testCallsInAGroupAreOldestFirst() {
        // The store is newest first; the group must read top to bottom in time order.
        let groups = RepeatCallDetector.groups(in: [
            call("GET", "https://x.test/config", at: 9),
            call("GET", "https://x.test/config", at: 3),
            call("GET", "https://x.test/config", at: 6)
        ])
        let offsets = groups.first?.calls.map { $0.startedAt.timeIntervalSince(base) }
        XCTAssertEqual(offsets, [3, 6, 9])
    }

    func testRedirectHopDoesNotPairWithItsOwnFinalResponse() {
        let groups = RepeatCallDetector.groups(in: [
            call("GET", "https://x.test/download", at: 0, redirectHop: true),
            call("GET", "https://x.test/download", at: 0)
        ])
        XCTAssertTrue(groups.isEmpty)
    }

    func testOrderingIsBurstThenCountThenMostRecent() {
        let groups = RepeatCallDetector.groups(in: [
            // three calls, no burst
            call("GET", "https://x.test/many", at: 0),
            call("GET", "https://x.test/many", at: 10),
            call("GET", "https://x.test/many", at: 20),
            // two calls, burst
            call("GET", "https://x.test/burst", at: 30),
            call("GET", "https://x.test/burst", at: 30.5),
            // two calls, no burst, older
            call("GET", "https://x.test/old", at: 1),
            call("GET", "https://x.test/old", at: 5),
            // two calls, no burst, newer
            call("GET", "https://x.test/new", at: 40),
            call("GET", "https://x.test/new", at: 50)
        ])
        XCTAssertEqual(groups.map(\.path), ["/burst", "/many", "/new", "/old"])
    }
}
