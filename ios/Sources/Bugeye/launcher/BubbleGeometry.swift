import CoreGraphics
import Foundation
import UIKit

/// Where the bubble rests: where a fling would land, on the nearer side and inside the safe area.
enum BubbleGeometry {
    static let diameter: CGFloat = 52
    static let margin: CGFloat = 8
    static let topInset: CGFloat = 60
    static let bottomInset: CGFloat = 44
    /// How far ahead, in seconds, the release velocity looks to find the landing point.
    static let projection: CGFloat = 0.2

    static func projected(_ position: CGFloat, velocity: CGFloat) -> CGFloat { position + projection * velocity }

    /// The resting centre for a release at `center` moving at `velocity` (points per second).
    /// `safeArea` keeps it off the Dynamic Island and the home indicator, which sit at the sides in landscape.
    static func landing(
        from center: CGPoint, velocity: CGPoint = .zero, in bounds: CGRect, safeArea: UIEdgeInsets = .zero
    ) -> CGPoint {
        let half = diameter / 2
        let minY = bounds.minY + half + max(topInset, safeArea.top)
        let maxY = bounds.maxY - half - max(bottomInset, safeArea.bottom)
        let leftX = bounds.minX + half + margin + safeArea.left
        let rightX = bounds.maxX - half - margin - safeArea.right
        let x = projected(center.x, velocity: velocity.x)
        let y = projected(center.y, velocity: velocity.y)
        return CGPoint(x: x < bounds.midX ? leftX : rightX, y: min(max(y, minY), max(minY, maxY)))
    }
}

/// Finger velocity from the last tenth of a second of samples, so a pause before lifting reads as no fling.
struct VelocityTracker {
    static let window: TimeInterval = 0.1

    private var samples: [(time: TimeInterval, point: CGPoint)] = []

    mutating func add(_ point: CGPoint, at time: TimeInterval) {
        samples.append((time, point))
        samples.removeAll { time - $0.time > Self.window }
    }

    mutating func reset() { samples.removeAll() }

    /// Points per second, or zero when the finger has been still since before the window.
    func velocity(at time: TimeInterval) -> CGPoint {
        guard let first = samples.first, let last = samples.last, time - last.time <= Self.window else { return .zero }
        let span = last.time - first.time
        guard span > 0.005 else { return .zero }
        return CGPoint(x: (last.point.x - first.point.x) / span, y: (last.point.y - first.point.y) / span)
    }
}
