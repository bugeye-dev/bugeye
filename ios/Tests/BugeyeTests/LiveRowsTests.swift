import Combine
import XCTest

@testable import Bugeye

final class LiveRowsTests: XCTestCase {
    private struct Row: Identifiable { let id: Int }

    private func rows(_ ids: Int...) -> [Row] { ids.map(Row.init) }

    func testLiveShowsEverythingAndCountsNothing() {
        let slice = LiveWindow.slice(rows(3, 2, 1), hold: .live)
        XCTAssertEqual(slice.rows.map(\.id), [3, 2, 1])
        XCTAssertEqual(slice.newCount, 0)
    }

    func testHeldListStaysStillAndCountsWhatArrivedAbove() {
        let slice = LiveWindow.slice(rows(5, 4, 3, 2, 1), hold: .held(newest: 3))
        XCTAssertEqual(slice.rows.map(\.id), [3, 2, 1])
        XCTAssertEqual(slice.newCount, 2)
    }

    func testHeldEmptyListCountsEverything() {
        let slice = LiveWindow.slice(rows(2, 1), hold: .held(newest: nil))
        XCTAssertTrue(slice.rows.isEmpty)
        XCTAssertEqual(slice.newCount, 2)
    }

    func testHeldRowThatIsGoneReleasesTheList() {
        let slice = LiveWindow.slice(rows(9, 8), hold: .held(newest: 3))
        XCTAssertEqual(slice.rows.map(\.id), [9, 8])
        XCTAssertEqual(slice.newCount, 0)
    }

    func testArrivedCountsRowsAboveThePreviousNewest() {
        XCTAssertEqual(LiveWindow.arrived(rows(4, 3, 2, 1), since: 2), 2)
        XCTAssertEqual(LiveWindow.arrived(rows(2, 1), since: 2), 0)
        XCTAssertEqual(LiveWindow.arrived(rows(2, 1), since: nil), 2)
    }

    func testBurstsAreCoalescedToTheInterval() {
        let subject = CurrentValueSubject<[Row], Never>([])
        let feed = LiveFeed(subject.eraseToAnyPublisher(), current: [], interval: 0.2)
        for count in 1...50 { subject.send(Array((1...count).reversed()).map(Row.init)) }
        let done = expectation(description: "settled")
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) {
            XCTAssertEqual(feed.rows.count, 50)
            XCTAssertGreaterThan(feed.batch, LiveWindow.burst)
            done.fulfill()
        }
        wait(for: [done], timeout: 3)
        XCTAssertEqual(LiveWindow.interval, 0.25)
    }
}
