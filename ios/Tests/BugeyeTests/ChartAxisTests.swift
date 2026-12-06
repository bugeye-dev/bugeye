import XCTest

@testable import Bugeye

final class ChartAxisTests: XCTestCase {
    func testAMemoryAxisHugsTheDataInsteadOfStartingAtZero() {
        let axis = ChartAxis.fit(low: 500, high: 520, zeroBased: false, minSpan: 20)
        XCTAssertTrue((480...500).contains(axis.floor))
        XCTAssertTrue((520...545).contains(axis.ceiling))
        XCTAssertTrue((0.3...0.7).contains(axis.fraction(510)))
    }

    func testACpuAxisStartsAtZeroAndANoisyFlatLineStaysFlat() {
        let axis = ChartAxis.fit(low: 1, high: 3, zeroBased: true, minSpan: 10)
        XCTAssertEqual(axis.floor, 0)
        XCTAssertEqual(axis.ceiling, 10, accuracy: 0.01)
        XCTAssertLessThan(axis.fraction(3), 0.4)
    }

    func testAConstantLineKeepsTheMinimumSpanAndNeverGoesBelowZero() {
        let axis = ChartAxis.fit(low: 3, high: 3, zeroBased: false, minSpan: 20)
        XCTAssertEqual(axis.floor, 0)
        XCTAssertGreaterThanOrEqual(axis.ceiling - axis.floor, 20)
        XCTAssertEqual(axis.fraction(-5), 0)
        XCTAssertEqual(axis.fraction(1_000), 1)
    }
}
