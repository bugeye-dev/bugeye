import Foundation

/// The y-range a chart draws: `floor` at the bottom edge and `ceiling` at the top.
struct ChartAxis: Equatable {
    let floor: Double
    let ceiling: Double

    private static let margin = 0.15

    /// Fits the visible data with a margin. Zero-based charts (CPU) start at 0; others start a margin under
    /// the lowest reading so a steady line sits mid-chart. `minSpan` stops noise filling the height.
    static func fit(low: Double, high: Double, zeroBased: Bool, minSpan: Double) -> ChartAxis {
        let span = max(high - low, 0)
        let pad = max(span * margin, minSpan * 0.25)
        let floor = zeroBased ? 0 : max(0, low - pad)
        return ChartAxis(floor: floor, ceiling: max(high + pad, floor + minSpan))
    }

    func fraction(_ value: Double) -> Double {
        min(max((value - floor) / (ceiling - floor), 0), 1)
    }
}
