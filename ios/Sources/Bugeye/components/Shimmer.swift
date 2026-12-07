import SwiftUI

/// A soft lighter band sweeping across the view while `active` and on screen; static under Reduce Motion.
struct Shimmer: ViewModifier {
    let active: Bool

    /// Snapshot tests pin the band here instead of reading the clock.
    nonisolated(unsafe) static var fixedPhase: Double?

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var onScreen = false

    func body(content: Content) -> some View {
        if active {
            content
                .overlay(band)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("In flight")
                .onAppear { onScreen = true }
                .onDisappear { onScreen = false }
        } else {
            content
        }
    }

    @ViewBuilder
    private var band: some View {
        if !reduceMotion {
            TimelineView(.animation(paused: !onScreen && Self.fixedPhase == nil)) { timeline in
                GeometryReader { proxy in
                    let phase =
                        Self.fixedPhase ?? timeline.date.timeIntervalSinceReferenceDate
                        .truncatingRemainder(dividingBy: Motion.shimmerSweep) / Motion.shimmerSweep
                    let width = proxy.size.width
                    LinearGradient(
                        colors: [.clear, BugeyeTheme.surface.opacity(0.7), .clear],
                        startPoint: .leading, endPoint: .trailing
                    )
                    .frame(width: width)
                    .offset(x: (phase * 2 - 1) * width)
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: Radius.tile, style: .continuous))
            .allowsHitTesting(false)
        }
    }
}
