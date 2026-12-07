import XCTest

@testable import Bugeye

final class ToolRankingTests: XCTestCase {
    private func opened(_ tools: [HubTool: Int], top: [HubTool]? = nil) -> ToolRanking {
        var ranking = ToolRanking(counts: tools, top: top)
        ranking.rerank()
        return ranking
    }

    func testDefaultsHoldBelowTheThreshold() {
        let ranking = opened([.flags: 19])
        XCTAssertEqual(ranking.top, [.network, .mocks, .activity, .preferences])
        XCTAssertEqual(ranking.others.first, .links)
    }

    func testTopFourFollowTheCountsOnceTwentyOpensAreIn() {
        let ranking = opened([.flags: 8, .performance: 6, .connectivity: 4, .launch: 2])
        XCTAssertEqual(ranking.top, [.flags, .performance, .connectivity, .launch])
    }

    func testAnOutsiderNeedsTwentyPercentOverTheFourth() {
        let current: [HubTool] = [.network, .mocks, .activity, .preferences]
        let counts: [HubTool: Int] = [.network: 10, .mocks: 10, .activity: 10, .preferences: 10, .flags: 11]
        XCTAssertEqual(
            opened(counts, top: current).top.sorted { $0.rawValue < $1.rawValue },
            current.sorted { $0.rawValue < $1.rawValue })
        let beaten = opened([.network: 10, .mocks: 10, .activity: 10, .preferences: 10, .flags: 12], top: current)
        XCTAssertTrue(beaten.top.contains(.flags))
        XCTAssertEqual(beaten.top.count, 4)
    }

    func testOpeningDoesNotMoveTilesUntilTheNextRerank() {
        var ranking = ToolRanking()
        for _ in 0..<30 { ranking.recordOpen(.performance) }
        XCTAssertEqual(ranking.top, [.network, .mocks, .activity, .preferences])
        ranking.rerank()
        XCTAssertEqual(ranking.top.first, .performance)
    }

    func testStorePersistsCountsAndTheTopFour() {
        let suite = "dev.bugeye.tests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }
        let first = ToolRankingStore(defaults: defaults)
        for _ in 0..<25 { first.recordOpen(.flags) }
        XCTAssertEqual(first.ranking.top, [.network, .mocks, .activity, .preferences])
        let reopened = ToolRankingStore(defaults: defaults)
        XCTAssertEqual(reopened.ranking.top.first, .flags)
        XCTAssertEqual(reopened.ranking.counts[.flags], 25)
    }
}
