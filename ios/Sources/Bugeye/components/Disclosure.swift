import SwiftUI

enum Disclosure {
    /// A disclosure with more children than this opens at once.
    static let instantAbove = 50

    /// Runs `change` with the unfold animation, or with none past `instantAbove` children.
    static func toggle(children: Int, reduced: Bool, _ change: () -> Void) {
        if children > instantAbove {
            var transaction = Transaction()
            transaction.disablesAnimations = true
            withTransaction(transaction, change)
        } else {
            withAnimation(Motion.respecting(reduced, Motion.spatial), change)
        }
    }
}

/// A chevron that turns a quarter when its section opens.
struct DisclosureChevron: View {
    let open: Bool
    var size: CGFloat = 14

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        Image(systemName: "chevron.right").font(.system(size: size, weight: .semibold))
            .rotationEffect(.degrees(open ? 90 : 0))
            .animation(reduceMotion ? nil : Motion.effects, value: open)
    }
}

extension AnyTransition {
    /// Children fade in with a short drop, never sliding over the rows above; only a fade when motion is reduced.
    static func unfold(reduced: Bool) -> AnyTransition {
        reduced ? .opacity : .opacity.combined(with: .offset(y: -Space.s8))
    }
}
