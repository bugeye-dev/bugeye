import XCTest
@testable import Bugeye

final class LaunchStatsTests: XCTestCase {

    private var fileURL: URL!

    override func setUp() {
        super.setUp()
        fileURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("bugeye-benchmarks-\(UUID().uuidString).json")
    }

    override func tearDown() {
        try? FileManager.default.removeItem(at: fileURL)
        super.tearDown()
    }

    func testKeepsTheLastElevenNewestFirstAndAverages() {
        let store = LaunchStats(fileURL: fileURL)
        settle()
        for duration in 1...13 {
            store.add(.coldStart, durationMs: duration * 100)
        }
        let durations = store.samples[.coldStart]?.map(\.durationMs)
        XCTAssertEqual(durations?.count, LaunchStats.maxSamples)
        XCTAssertEqual(durations?.first, 1300)
        XCTAssertEqual(durations?.last, 300)
        XCTAssertEqual(store.average(.coldStart), 800)  // mean of 300…1300
        XCTAssertNil(store.average(.hotStart))
    }

    func testSamplesSurviveARelaunch() {
        let store = LaunchStats(fileURL: fileURL)
        store.add(.fullyDrawn, durationMs: 2400, prewarmed: true)
        store.add(.hotStart, durationMs: 180)
        settle()
        store.flush()

        let relaunched = LaunchStats(fileURL: fileURL)
        settle()
        XCTAssertEqual(relaunched.samples[.fullyDrawn]?.first?.durationMs, 2400)
        XCTAssertEqual(relaunched.samples[.fullyDrawn]?.first?.prewarmed, true)
        XCTAssertEqual(relaunched.samples[.hotStart]?.first?.durationMs, 180)
    }

    func testNegativeDurationsAreDropped() {
        let store = LaunchStats(fileURL: fileURL)
        store.add(.coldStart, durationMs: -5)
        XCTAssertNil(store.samples[.coldStart])
    }

    func testAnUnknownMetricInTheFileIsSkippedNotFatal() throws {
        let json =
            #"{"format":"bugeye/launch-stats","version":1,"samples":[{"metric":"coldStart","durationMs":900,"timestamp":1800000000000},{"metric":"warpDrive","durationMs":1,"timestamp":1}]}"#
        try Data(json.utf8).write(to: fileURL)
        let store = LaunchStats(fileURL: fileURL)
        settle()
        XCTAssertEqual(store.samples[.coldStart]?.first?.durationMs, 900)
        XCTAssertEqual(store.samples.count, 1)
    }

    func testTheFileIsAFlatOldestFirstSampleListInSpecNames() throws {
        let store = LaunchStats(fileURL: fileURL)
        store.add(.coldStart, durationMs: 100, prewarmed: true)
        store.add(.fullyDrawn, durationMs: 200)
        settle()
        store.flush()
        let object = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: fileURL)) as? [String: Any])
        let samples = try XCTUnwrap(object["samples"] as? [[String: Any]])
        XCTAssertEqual(samples.map { $0["metric"] as? String }, ["coldStart", "fullyDrawn"])
        XCTAssertEqual(samples.first?["prewarmed"] as? Bool, true)
        XCTAssertNil(samples.last?["prewarmed"], "false is omitted")
    }

    func testProcessStartIsInThePast() throws {
        let started = try XCTUnwrap(LaunchTimer.processStartDate())
        XCTAssertLessThan(started, Date())
        XCTAssertGreaterThan(started, Date().addingTimeInterval(-24 * 60 * 60))
    }
}
