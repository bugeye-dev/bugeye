import SwiftUI
import UIKit

struct IconTile: View {
    let symbol: String
    var tone = BugeyeTheme.Tone.violet
    var size: CGFloat = 36
    var radius: CGFloat = Radius.sm

    var body: some View {
        Image(systemName: symbol).font(.system(size: size * 0.5, weight: .semibold))
            .foregroundColor(tone.ink)
            .frame(width: size, height: size)
            .background(tone.fill, in: RoundedRectangle(cornerRadius: radius, style: .continuous))
            .accessibilityHidden(true)
    }
}

/// A home tile: icon tile with an optional pill, a title and one quiet live line.
struct ToolTile<Pill: View>: View {
    let symbol: String
    let title: String
    let subtitle: String
    var tone = BugeyeTheme.Tone.violet
    @ViewBuilder var pill: () -> Pill

    var body: some View {
        VStack(alignment: .leading, spacing: Space.s12) {
            HStack(alignment: .top) {
                IconTile(symbol: symbol, tone: tone)
                Spacer(minLength: Space.s4)
                pill()
            }
            VStack(alignment: .leading, spacing: Space.s2) {
                Text(title).font(.bugeye(.bodyStrong)).foregroundColor(BugeyeTheme.textPrimary).lineLimit(1)
                Text(subtitle).font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary).lineLimit(2)
                    .monospacedDigit()
            }
        }
        .frame(maxWidth: .infinity, minHeight: 96, alignment: .topLeading)
        .padding(14)
        .cardBackground()
        .contentShape(Rectangle())
    }
}

/// An icon above a name, for the tools that do not earn a tile.
struct ToolSquare: View {
    let symbol: String
    let title: String

    var body: some View {
        VStack(spacing: Space.s8) {
            Image(systemName: symbol).font(.system(size: 20, weight: .regular)).foregroundColor(BugeyeTheme.textPrimary)
            Text(title).font(.bugeye(.supportingStrong)).foregroundColor(BugeyeTheme.textPrimary)
                .multilineTextAlignment(.center).lineLimit(2).minimumScaleFactor(0.85)
        }
        .frame(maxWidth: .infinity, minHeight: 84).padding(.horizontal, Space.s8).padding(.vertical, Space.s12)
        .cardBackground()
        .contentShape(Rectangle())
    }
}

/// A tool as a list row, for the largest text sizes where a square would break its name.
struct ToolListRow: View {
    let symbol: String
    let title: String

    var body: some View {
        HStack(spacing: Space.s12) {
            Image(systemName: symbol).font(.system(size: 20, weight: .regular)).foregroundColor(BugeyeTheme.textPrimary)
                .accessibilityHidden(true)
            Text(title).font(.bugeye(.supportingStrong)).foregroundColor(BugeyeTheme.textPrimary)
                .fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 0)
        }
        .padding(.horizontal, Space.s16).padding(.vertical, Space.s12)
        .frame(maxWidth: .infinity, minHeight: Space.touch, alignment: .leading)
        .contentShape(Rectangle())
    }
}

/// The status code as a 40 pt tile (48 on the call header, 32 in the bubble peek): tinted red on failure, accent when mocked, a shimmer in flight.
struct StatusTile: View {
    enum Kind { case neutral, success, failure, mocked }

    let text: String
    var kind = Kind.neutral
    var size: CGFloat = 40
    var inFlight = false
    /// An SF Symbol shown instead of the text, as the bubble peek does for a crash.
    var symbol: String?

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    /// The code rolls in and the colour settles when this row's call finishes; a row scrolled into view
    /// is built once and never animates.
    var body: some View {
        label.frame(width: size, height: size)
            .background(fill, in: RoundedRectangle(cornerRadius: Radius.tile, style: .continuous))
            .modifier(Shimmer(active: inFlight))
            .animation(Motion.respecting(reduceMotion, Motion.spatial), value: inFlight ? "" : text)
            .animation(Motion.effects, value: kind)
    }

    @ViewBuilder private var label: some View {
        if let symbol {
            Image(systemName: symbol).font(.system(size: 16, weight: .medium)).foregroundColor(ink)
        } else {
            Text(inFlight ? "" : text).font(.bugeye(role)).monospacedDigit()
                .contentTransition(reduceMotion ? .opacity : .numericText())
                .foregroundColor(ink).minimumScaleFactor(0.4).lineLimit(1)
        }
    }

    private var role: TypeRole { size > 40 ? .titleLarge : size < 40 ? .supportingStrong : .bodyStrong }

    private var fill: Color {
        switch kind {
        case .neutral: return BugeyeTheme.subtle
        case .success: return BugeyeTheme.successSubtle
        case .failure: return BugeyeTheme.dangerSubtle
        case .mocked: return BugeyeTheme.accentSubtle
        }
    }

    private var ink: Color {
        switch kind {
        case .neutral: return BugeyeTheme.textSecondary
        case .success: return BugeyeTheme.successText
        case .failure: return BugeyeTheme.dangerText
        case .mocked: return BugeyeTheme.accentText
        }
    }
}

/// Values over small labels in tabular figures. A cell with `detail` shows its exact value on tap.
struct StatsStrip: View {
    struct Cell: Identifiable {
        let id = UUID()
        let value: String
        let label: String
        var detail: String?
    }

    let cells: [Cell]
    var inCard = false
    @State private var shown: UUID?

    var body: some View {
        // Cells stack when a row can't fit every value whole, as at the largest text sizes.
        ViewThatFits(in: .horizontal) {
            EqualColumns {
                ForEach(Array(cells.enumerated()), id: \.element.id) { index, cell in
                    button(cell, stacked: false)
                        .overlay(alignment: .leading) {
                            if index > 0 {
                                Rectangle().fill(BugeyeTheme.border).frame(width: 1).padding(.vertical, Space.s12)
                            }
                        }
                }
            }
            VStack(spacing: 0) {
                ForEach(Array(cells.enumerated()), id: \.element.id) { index, cell in
                    if index > 0 {
                        Rectangle().fill(BugeyeTheme.border).frame(height: 1).padding(.horizontal, Space.s12)
                    }
                    button(cell, stacked: true)
                }
            }
        }
        .background {
            if inCard {
                RoundedRectangle(cornerRadius: Radius.sm, style: .continuous).fill(BugeyeTheme.subtle)
            }
        }
        .frame(maxWidth: .infinity)
        .modifier(StripChrome(inCard: inCard))
    }

    private func button(_ cell: Cell, stacked: Bool) -> some View {
        let detail = shown == cell.id ? cell.detail : nil
        return Button {
            guard cell.detail != nil else { return }
            withAnimation(Motion.ease()) { shown = shown == cell.id ? nil : cell.id }
        } label: {
            VStack(alignment: stacked ? .leading : .center, spacing: Space.s2) {
                if stacked {
                    valueText(detail ?? cell.value).fixedSize(horizontal: false, vertical: true)
                    Text(cell.label).font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary)
                } else {
                    // The value sets the column's width; a tapped detail shrinks to fit over it.
                    valueText(cell.value).lineLimit(1).opacity(detail == nil ? 1 : 0)
                        .frame(maxWidth: .infinity)
                        .overlay {
                            if let detail { valueText(detail).lineLimit(1).minimumScaleFactor(0.5) }
                        }
                    Text(cell.label).font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary)
                        .lineLimit(1)
                }
            }
            .padding(.horizontal, stacked ? Space.s16 : Space.s4).padding(.vertical, Space.s12)
            .frame(maxWidth: .infinity, alignment: stacked ? .leading : .center)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(cell.label) \(cell.detail ?? cell.value)")
    }

    private func valueText(_ text: String) -> some View {
        Text(text).font(.bugeye(.titleLarge)).monospacedDigit().foregroundColor(BugeyeTheme.textPrimary)
    }
}

/// Equal columns, each as wide as the widest cell wants, so a row only fits when every cell does.
private struct EqualColumns: Layout {
    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let sizes = subviews.map { $0.sizeThatFits(.unspecified) }
        let width = proposal.width ?? (sizes.map(\.width).max() ?? 0) * CGFloat(subviews.count)
        return CGSize(width: width, height: sizes.map(\.height).max() ?? 0)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        guard !subviews.isEmpty else { return }
        let width = bounds.width / CGFloat(subviews.count)
        for (index, subview) in subviews.enumerated() {
            subview.place(
                at: CGPoint(x: bounds.minX + CGFloat(index) * width, y: bounds.minY),
                proposal: ProposedViewSize(width: width, height: bounds.height))
        }
    }
}

private struct StripChrome: ViewModifier {
    let inCard: Bool

    func body(content: Content) -> some View {
        if inCard { content } else { content.cardBackground() }
    }
}

struct InfoRow: View {
    let label: String
    let value: String
    var mono = false
    /// Drawn in the shared JSON look.
    var json = false
    var copyable = true
    /// True while this row's value shows the check.
    var copied = false
    var onCopy: ((String) -> Void)?

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: Space.s12) {
            Text(label).font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary)
                .frame(width: 104, alignment: .leading)
            Group {
                if copied {
                    Label("Copied", systemImage: "checkmark").font(.bugeye(.bodyStrong))
                        .foregroundColor(BugeyeTheme.accentText).transition(.copySwap(reduced: reduceMotion))
                } else if json {
                    JsonText(text: value, well: false).transition(.copySwap(reduced: reduceMotion))
                } else {
                    Text(value.isEmpty ? "—" : value)
                        .font(mono ? .bugeye(.mono) : .bugeye(.body))
                        .foregroundColor(BugeyeTheme.textPrimary).textSelection(.enabled)
                        .transition(.copySwap(reduced: reduceMotion))
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .animation(Motion.respecting(reduceMotion, Motion.spatialFast), value: copied)
        }
        .padding(.vertical, Space.s8)
        .contentShape(Rectangle())
        .onTapGesture {
            guard copyable, let onCopy else { return }
            onCopy(value)
        }
        .accessibilityElement(children: .combine)
    }
}

struct InfoItem: Identifiable {
    let label: String
    let value: String
    var mono = false
    var json = false
    var id: String { label }
}

/// Label and value rows, split by hairlines. Tapping a row copies its value.
struct InfoCard: View {
    let rows: [InfoItem]
    /// The label of the row showing its check, when the screen keeps a `Copier`.
    var copiedLabel: String?
    /// Called with the row's label and value.
    var onCopy: ((String, String) -> Void)?

    var body: some View {
        VStack(spacing: 0) {
            DividedRows(data: rows, inset: 0) { row in
                InfoRow(
                    label: row.label, value: row.value, mono: row.mono, json: row.json, copied: copiedLabel == row.label
                ) { onCopy?(row.label, $0) }
            }
        }
        .padding(.horizontal, Space.s16).padding(.vertical, Space.s4)
        .frame(maxWidth: .infinity, alignment: .leading)
        .cardBackground()
    }
}

/// Pre-formatted text in a subtle well, with an optional header and copy button.
struct CodeBlock: View {
    var title: String?
    let text: AttributedString
    var copied = false
    var onCopy: (() -> Void)?

    var body: some View {
        VStack(alignment: .leading, spacing: Space.s8) {
            if title != nil || onCopy != nil {
                HStack {
                    if let title {
                        Text(title).font(.bugeye(.supportingStrong)).foregroundColor(BugeyeTheme.textPrimary)
                    }
                    Spacer()
                    if let onCopy {
                        CopyButton(copied: copied, action: onCopy)
                    }
                }
            }
            Text(text).font(.bugeye(.mono)).lineSpacing(3).textSelection(.enabled)
                .frame(maxWidth: .infinity, alignment: .leading).padding(Space.s12)
                .background(BugeyeTheme.subtle, in: RoundedRectangle(cornerRadius: Radius.sm, style: .continuous))
        }
    }
}

struct Callout: View {
    var symbol = "info.circle"
    var tone = BugeyeTheme.Tone.violet
    let title: String
    var message: String?
    var linkTitle: String?
    var onLink: (() -> Void)?

    var body: some View {
        HStack(spacing: Space.s12) {
            Image(systemName: symbol).font(.system(size: 18, weight: .semibold)).foregroundColor(tone.ink)
                .frame(width: 32, height: 32)
                .background(BugeyeTheme.surface, in: RoundedRectangle(cornerRadius: Radius.sm, style: .continuous))
            VStack(alignment: .leading, spacing: Space.s2) {
                Text(title).font(.bugeye(.supportingStrong)).foregroundColor(BugeyeTheme.textPrimary)
                if let message {
                    Text(message).font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            if let linkTitle, let onLink { LinkButton(title: linkTitle, action: onLink) }
        }
        .padding(14)
        .background(tone.fill, in: RoundedRectangle(cornerRadius: Radius.md, style: .continuous))
    }
}

struct EmptyState: View {
    /// Off in screenshot tests, where nothing appears on screen to start the entrance.
    static var animatesEntrance = true

    let systemImage: String
    let title: String
    let message: String
    var actionTitle: String?
    var action: (() -> Void)?
    @State private var entered = !EmptyState.animatesEntrance
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        VStack(spacing: 0) {
            Spacer()
            IconTile(symbol: systemImage, tone: .violet, size: 56, radius: Radius.tile).modifier(Enter(0, entered))
            Text(title).font(.bugeye(.titleLarge)).foregroundColor(BugeyeTheme.textPrimary).padding(.top, Space.s20)
                .modifier(Enter(1, entered))
            Text(message).font(.bugeye(.body)).foregroundColor(BugeyeTheme.textSecondary).multilineTextAlignment(
                .center
            )
            .frame(maxWidth: 290).padding(.top, Space.s8).modifier(Enter(1, entered))
            if let actionTitle, let action {
                BugeyeButton(title: actionTitle, action: action).frame(maxWidth: 240).padding(.top, Space.s24)
                    .modifier(Enter(2, entered))
            }
            Spacer()
        }
        .padding(.horizontal, Space.s32).padding(.vertical, Space.s48)
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .contain)
        .onAppear {
            if reduceMotion { entered = true } else { withAnimation(Motion.gentle) { entered = true } }
        }
    }

    /// Fade and a 12 pt rise; the parts follow 60 ms apart.
    private struct Enter: ViewModifier {
        let step: Int
        let entered: Bool

        init(_ step: Int, _ entered: Bool) {
            self.step = step
            self.entered = entered
        }

        @Environment(\.accessibilityReduceMotion) private var reduceMotion

        func body(content: Content) -> some View {
            content.opacity(entered ? 1 : 0).offset(y: entered || reduceMotion ? 0 : 12)
                .animation(Motion.gentle.delay(Double(step) * 0.06), value: entered)
        }
    }
}

/// The home card: monogram, app name, version and build type. Info only.
struct IdentityCard: View {
    let name: String
    let version: String
    let buildType: String
    @Environment(\.colorScheme) private var scheme

    /// Side by side while it fits; otherwise the name and version get a line of their own.
    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: Space.s16) {
                monogram
                VStack(alignment: .leading, spacing: Space.s2) {
                    Text(name).font(.bugeye(.pageTitle)).foregroundColor(BugeyeTheme.textPrimary).lineLimit(1)
                    versionText.lineLimit(1)
                }
                Spacer(minLength: Space.s8)
                Tag(text: buildType, kind: .accent)
            }
            VStack(alignment: .leading, spacing: Space.s12) {
                HStack {
                    monogram
                    Spacer(minLength: Space.s8)
                    Tag(text: buildType, kind: .accent)
                }
                VStack(alignment: .leading, spacing: Space.s2) {
                    Text(name).font(.bugeye(.pageTitle)).foregroundColor(BugeyeTheme.textPrimary)
                    versionText
                }
                .fixedSize(horizontal: false, vertical: true)
            }
        }
        .padding(Space.s16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            BugeyeTheme.identityGradient(scheme), in: RoundedRectangle(cornerRadius: Radius.lg, style: .continuous)
        )
        .overlay(RoundedRectangle(cornerRadius: Radius.lg, style: .continuous).stroke(BugeyeTheme.border, lineWidth: 1))
        .accessibilityElement(children: .combine)
    }

    private var monogram: some View {
        Text(String(name.first.map { Character($0.uppercased()) } ?? "B"))
            .font(.bugeye(.pageTitle)).foregroundColor(BugeyeTheme.onAccent)
            .frame(width: 52, height: 52)
            .background(BugeyeTheme.accent, in: RoundedRectangle(cornerRadius: Radius.md, style: .continuous))
            .accessibilityHidden(true)
    }

    private var versionText: Text {
        Text(version).font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary).monospacedDigit()
    }
}

extension UIApplication {
    func dismissKeyboard() {
        sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
    }
}

extension View {
    /// Explicit colour: placeholders on custom surfaces inherit theme colours and can go invisible.
    func placeholder(shown: Bool, text: String) -> some View {
        overlay(alignment: .leading) {
            if shown {
                Text(text).foregroundColor(BugeyeTheme.textTertiary).lineLimit(1).minimumScaleFactor(0.7)
                    .allowsHitTesting(false)
            }
        }
    }

    /// Drag the list to put the keyboard away; otherwise the next row tap is spent closing it.
    func dismissesKeyboardOnScroll() -> some View { scrollDismissesKeyboard(.immediately) }
}
