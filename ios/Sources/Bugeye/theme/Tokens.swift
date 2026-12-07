import SwiftUI

enum Space {
    static let s2: CGFloat = 2
    static let s4: CGFloat = 4
    static let s6: CGFloat = 6
    static let s8: CGFloat = 8
    static let s10: CGFloat = 10
    static let s12: CGFloat = 12
    static let s16: CGFloat = 16
    static let s20: CGFloat = 20
    static let s24: CGFloat = 24
    static let s32: CGFloat = 32
    static let s40: CGFloat = 40
    static let s48: CGFloat = 48
    static let gutter: CGFloat = 16
    static let touch: CGFloat = 44
}

enum Radius {
    static let xs: CGFloat = 4
    static let sm: CGFloat = 8
    static let tile: CGFloat = 12
    static let md: CGFloat = 16
    static let panel: CGFloat = 20
    static let lg: CGFloat = 24
    static let pill: CGFloat = 999
}

enum Motion {
    static let fast = 0.18
    static let base = 0.28
    static let slow = 0.62

    /// cubic-bezier(0.16, 1, 0.3, 1)
    static func ease(_ duration: Double = fast) -> Animation { .timingCurve(0.16, 1, 0.3, 1, duration: duration) }

    /// cubic-bezier(0.65, 0, 0.35, 1)
    static func easeInOut(_ duration: Double = base) -> Animation { .timingCurve(0.65, 0, 0.35, 1, duration: duration) }

    static let snappy = Animation.spring(response: 0.237, dampingFraction: 0.8)
    static let gentle = Animation.spring(response: 0.322, dampingFraction: 0.9)
    static let pop = Animation.spring(response: 0.281, dampingFraction: 0.55)

    /// Rows, panels and indicators moving: nearly critically damped, so data never bounces.
    static let spatial = Animation.spring(response: 0.24, dampingFraction: 0.9)
    /// Chevrons and small pops.
    static let spatialFast = Animation.spring(response: 0.17, dampingFraction: 0.9)
    /// Colour and alpha.
    static let effects = Animation.spring(response: 0.16, dampingFraction: 1)
    static let fadeIn = Animation.easeOut(duration: 0.15)
    /// A new live row opening: critically damped, stiffness 700.
    static let fold = Animation.spring(response: 0.237, dampingFraction: 1)
    /// The fade that goes with the fold.
    static let foldFade = Animation.timingCurve(0.05, 0.7, 0.1, 1, duration: 0.15)
    static let fadeOut = Animation.easeIn(duration: 0.1)

    /// Light and dark cross-fading into each other.
    static let themeFade: TimeInterval = 0.22

    /// One sweep of the in-flight shimmer.
    static let shimmerSweep: TimeInterval = 1.2

    /// How long a Copy control keeps its check.
    static let copiedHold: TimeInterval = 1.2

    /// The animation, or a short fade when the user asked for less motion.
    static func respecting(_ reduced: Bool, _ animation: Animation) -> Animation { reduced ? fadeIn : animation }
}

/// Elevation: cards sit flat; the raised footer and the soft card shadow are the only shadows. Dark has none.
enum Elevation {
    case soft, raised, e1

    /// The soft card shadow, also used by the cards drawn in UIKit.
    static let card = (ink: UInt32(0x01073C), opacity: 0.06, radius: CGFloat(6), y: CGFloat(1))
}

extension View {
    func bugeyeShadow(_ level: Elevation) -> some View { modifier(ShadowModifier(level: level)) }
}

private struct ShadowModifier: ViewModifier {
    let level: Elevation
    @Environment(\.colorScheme) private var scheme

    private static let ink = Color(rgb: 0x01073C)

    func body(content: Content) -> some View {
        if scheme == .dark {
            content
        } else {
            switch level {
            case .soft:
                let card = Elevation.card
                content.shadow(color: Color(rgb: card.ink).opacity(card.opacity), radius: card.radius, x: 0, y: card.y)
            case .raised: content.shadow(color: Color(rgb: 0x070D37).opacity(0.18), radius: 4, x: 0, y: -2)
            case .e1:
                content.shadow(color: Self.ink.opacity(0.05), radius: 1, x: 0, y: 1)
                    .shadow(color: Self.ink.opacity(0.04), radius: 4, x: 0, y: -2)
            }
        }
    }
}
