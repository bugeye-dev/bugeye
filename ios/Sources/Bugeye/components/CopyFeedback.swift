import SwiftUI
import UIKit

/// Remembers what was copied last, so the control that did it can show a check for a moment.
final class Copier: ObservableObject {
    /// The key of the copy still showing its check, or nil.
    @Published private(set) var copied: String?

    private let write: (String) -> Void
    private let confirm: () -> Void
    private let hold: TimeInterval
    private let schedule: (TimeInterval, DispatchWorkItem) -> Void
    private var reset: DispatchWorkItem?

    init(
        hold: TimeInterval = Motion.copiedHold,
        write: @escaping (String) -> Void = { UIPasteboard.general.string = $0 },
        confirm: @escaping () -> Void = Copier.confirmAndAnnounce,
        schedule: @escaping (TimeInterval, DispatchWorkItem) -> Void = {
            DispatchQueue.main.asyncAfter(deadline: .now() + $0, execute: $1)
        }
    ) {
        self.hold = hold
        self.write = write
        self.confirm = confirm
        self.schedule = schedule
    }

    /// Puts `value` on the pasteboard and marks `key` as copied until the hold is over.
    func copy(_ value: String, as key: String) {
        write(value)
        confirm()
        copied = key
        reset?.cancel()
        let item = DispatchWorkItem { [weak self] in self?.copied = nil }
        reset = item
        schedule(hold, item)
    }

    func isCopied(_ key: String) -> Bool { copied == key }

    static func confirmAndAnnounce() {
        Haptics.confirm()
        UIAccessibility.post(notification: .announcement, argument: "Copied")
    }
}

extension AnyTransition {
    /// A small scale and a fade in, a fade out; only a fade when motion is reduced.
    static func copySwap(reduced: Bool) -> AnyTransition {
        reduced
            ? .opacity
            : .asymmetric(insertion: .opacity.combined(with: .scale(scale: 0.85)), removal: .opacity)
    }
}

/// A small "Copy" button, ghost unless told otherwise: a check and "Copied" while `copied`.
struct CopyButton: View {
    var label = "Copy"
    var kind = BugeyeButton.Kind.ghost
    let copied: Bool
    let action: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        BugeyeButton(
            title: copied ? "Copied" : label, symbol: copied ? "checkmark" : "doc.on.doc", kind: kind, small: true,
            swaps: true, action: action
        )
        .accessibilityValue(copied ? "Copied" : "")
    }
}

/// An icon that becomes a check while `copied`, for controls with no label.
struct CopyGlyph: View {
    let symbol: String
    let copied: Bool

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        ZStack {
            if copied {
                Image(systemName: "checkmark").transition(.copySwap(reduced: reduceMotion))
            } else {
                Image(systemName: symbol).transition(.copySwap(reduced: reduceMotion))
            }
        }
        .font(.system(size: 18, weight: .semibold))
        .foregroundColor(copied ? BugeyeTheme.accentText : BugeyeTheme.textPrimary)
        .animation(Motion.respecting(reduceMotion, Motion.spatialFast), value: copied)
    }
}
