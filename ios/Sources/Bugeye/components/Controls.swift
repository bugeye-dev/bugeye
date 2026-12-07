import SwiftUI
import UIKit

enum Haptics {
    static func confirm() { UIImpactFeedbackGenerator(style: .light).impactOccurred() }
    static func tick() { UISelectionFeedbackGenerator().selectionChanged() }
    static func snap() { UIImpactFeedbackGenerator(style: .rigid).impactOccurred() }
}

struct BugeyeButton: View {
    enum Kind { case primary, outline, ghost }

    let title: String
    var symbol: String?
    var arrow = false
    var kind = Kind.primary
    var small = false
    /// 52 pt, for the one primary action pinned at the bottom of a screen.
    var tall = false
    var identifier: String?
    /// Changes of the title cross-fade with a small scale, as Copy does for "Copied".
    var swaps = false
    let action: () -> Void

    @Environment(\.isEnabled) private var isEnabled
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    // A continuous capsule's outline draws stray edges at the largest text sizes.
    private static let shape = Capsule(style: .circular)

    var body: some View {
        Button {
            if kind == .primary { Haptics.confirm() }
            action()
        } label: {
            content
                .foregroundColor(foreground)
                .padding(.horizontal, small ? Space.s16 : Space.s24).padding(.vertical, small ? Space.s6 : Space.s12)
                .frame(minHeight: small ? 32 : (tall ? 52 : 44))
                .frame(maxWidth: small ? nil : .infinity)
                .background(background, in: Self.shape)
                .overlay(
                    Self.shape.stroke(stroke, lineWidth: kind == .outline ? 1.5 : 1).opacity(kind == .primary ? 0 : 1)
                )
                .contentShape(Self.shape)
        }
        .buttonStyle(PressableStyle(scale: reduceMotion ? 1 : 0.985))
        .opacity(isEnabled ? 1 : 0.4)
        .animation(Motion.ease(), value: isEnabled)
        .animation(swaps ? Motion.respecting(reduceMotion, Motion.spatialFast) : nil, value: title)
        .accessibilityIdentifier(identifier ?? "")
    }

    /// A swapping label sits in one container, so the outgoing and incoming labels share a single capsule.
    @ViewBuilder
    private var content: some View {
        if swaps {
            ZStack { label.id(title).transition(.copySwap(reduced: reduceMotion)) }
        } else {
            label
        }
    }

    private var label: some View {
        HStack(spacing: Space.s8) {
            if let symbol { Image(systemName: symbol).font(.system(size: small ? 14 : 18, weight: .semibold)) }
            Text(title).font(.bugeye(small ? .labelSmall : .button)).lineLimit(1).minimumScaleFactor(0.8)
            if arrow { Image(systemName: "arrow.right").font(.system(size: 16, weight: .semibold)) }
        }
    }

    private var foreground: Color {
        switch kind {
        case .primary: return BugeyeTheme.onAccent
        case .outline: return BugeyeTheme.accentText
        case .ghost: return BugeyeTheme.accentText
        }
    }

    private var background: Color {
        kind == .primary ? BugeyeTheme.accent : (kind == .outline ? BugeyeTheme.surface : .clear)
    }
    private var stroke: Color { BugeyeTheme.accentText }
}

/// A 44 pt disc: surface with a hairline, or the accent for the primary one.
struct IconButton: View {
    let symbol: String
    let label: String
    var primary = false
    var identifier: String?
    let action: () -> Void

    var body: some View {
        Button(action: action) { IconFace(symbol: symbol, primary: primary) }
            .buttonStyle(PressableStyle())
            .accessibilityLabel(label)
            .accessibilityIdentifier(identifier ?? "")
    }
}

/// The round face of an [IconButton], shared with controls that are not plain buttons.
struct IconFace: View {
    let symbol: String
    var primary = false

    var body: some View {
        Image(systemName: symbol).font(.system(size: primary ? 16 : 18, weight: .semibold))
            .foregroundColor(primary ? BugeyeTheme.onAccent : BugeyeTheme.textPrimary)
            .frame(width: Space.touch, height: Space.touch)
            .background(primary ? BugeyeTheme.accent : BugeyeTheme.surface, in: Circle())
            .overlay(Circle().stroke(BugeyeTheme.border, lineWidth: primary ? 0 : 1))
            .bugeyeShadow(.e1)
    }
}

/// Text link with a small chevron.
struct LinkButton: View {
    let title: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: Space.s2) {
                Text(title).font(.bugeye(.link))
                Image(systemName: "chevron.right").font(.system(size: 10, weight: .bold))
            }
            .foregroundColor(BugeyeTheme.accentText)
            .frame(minHeight: 32).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

/// A single-select filter chip: off is a hairline pill, on is the accent tint with an accent stroke.
struct Chip: View {
    let title: String
    var count: Int?
    var symbol: String?
    let selected: Bool
    var identifier: String?
    /// With a namespace, the selected look is one shape that glides from chip to chip.
    var glide: Namespace.ID?
    let action: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        Button {
            Haptics.tick()
            action()
        } label: {
            HStack(spacing: Space.s6) {
                if let symbol { Image(systemName: symbol).font(.system(size: 14)) }
                Text(title)
                if let count { Text("\(count)").monospacedDigit() }
            }
            .font(.bugeye(.supportingStrong))
            .foregroundColor(selected ? BugeyeTheme.accentText : BugeyeTheme.textPrimary)
            .padding(.horizontal, 17).frame(height: 34)
            .background { backdrop }
            .animation(Motion.effects, value: selected)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
        .accessibilityIdentifier(identifier ?? "")
    }
}

extension Chip {
    @ViewBuilder
    fileprivate var backdrop: some View {
        ZStack {
            Capsule().fill(BugeyeTheme.surface)
            Capsule().stroke(BugeyeTheme.border, lineWidth: 1)
            if selected {
                let look = Capsule().fill(BugeyeTheme.accentSubtle)
                    .overlay(Capsule().stroke(BugeyeTheme.accentText, lineWidth: 1.5))
                if let glide { look.matchedGeometryEffect(id: "chip", in: glide) } else { look }
            }
        }
    }
}

struct FilterChips<Value: Hashable>: View {
    struct Item {
        let value: Value
        let title: String
        var count: Int?
    }

    let items: [Item]
    @Binding var selection: Value
    @Namespace private var glide
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: Space.s8) {
                ForEach(items.indices, id: \.self) { index in
                    Chip(
                        title: items[index].title, count: items[index].count, selected: items[index].value == selection,
                        glide: glide
                    ) {
                        withAnimation(Motion.respecting(reduceMotion, Motion.spatial)) {
                            selection = items[index].value
                        }
                    }
                }
            }
            .padding(.horizontal, Space.gutter).padding(.vertical, 2)
        }
    }
}

/// Segmented pills: the selected one is a pill that slides across.
struct Pills<Value: Hashable>: View {
    struct Item {
        let value: Value
        let title: String
    }

    let items: [Item]
    @Binding var selection: Value
    var fill = true
    @Namespace private var slide
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        HStack(spacing: Space.s4) {
            let large = dynamicTypeSize.isAccessibilitySize
            ForEach(items.indices, id: \.self) { index in
                let item = items[index]
                let on = item.value == selection
                Button {
                    Haptics.tick()
                    withAnimation(Motion.respecting(reduceMotion, Motion.spatial)) {
                        selection = item.value
                    }
                } label: {
                    Text(item.title).font(.bugeye(.tab)).tracking(0.2)
                        // One line per word at most, so a label wraps between words and shrinks before a word breaks.
                        .lineLimit(large ? 1 : item.title.split(separator: " ").count).minimumScaleFactor(0.5)
                        .foregroundColor(on ? BugeyeTheme.accentText : BugeyeTheme.textPrimary.opacity(0.7))
                        .padding(.horizontal, large ? Space.s6 : 18).padding(.vertical, 8)
                        .frame(maxWidth: fill ? .infinity : nil, minHeight: 36)
                        .background {
                            if on {
                                Capsule().fill(BugeyeTheme.accentSubtle).matchedGeometryEffect(id: "pill", in: slide)
                            }
                        }
                        .contentShape(Capsule())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(on ? .isSelected : [])
            }
        }
        .padding(Space.s4)
        .background(BugeyeTheme.surface, in: Capsule())
        .overlay(Capsule().stroke(BugeyeTheme.border, lineWidth: 1))
    }
}

struct SearchField: View {
    @Binding var text: String
    let placeholder: String
    var focus: FocusState<Bool>.Binding?

    var body: some View {
        HStack(spacing: Space.s10) {
            Image(systemName: "magnifyingglass").font(.system(size: 18)).foregroundColor(BugeyeTheme.textTertiary)
            field
            if !text.isEmpty {
                Button {
                    text = ""
                } label: {
                    Image(systemName: "xmark.circle.fill").foregroundColor(BugeyeTheme.textTertiary)
                }
                .accessibilityLabel("Clear search")
            }
        }
        .padding(.horizontal, Space.s16).frame(minHeight: 44)
        .background(BugeyeTheme.surface, in: Capsule())
        .overlay(Capsule().stroke(BugeyeTheme.border, lineWidth: 1))
    }

    @ViewBuilder
    private var field: some View {
        let base = TextField("", text: $text)
            .placeholder(shown: text.isEmpty, text: placeholder)
            .font(.bugeye(.search)).tracking(-0.25)
            .foregroundColor(BugeyeTheme.textPrimary)
            .tint(BugeyeTheme.accentText)
            .autocapitalization(.none)
            .disableAutocorrection(true)
            .submitLabel(.search)
            .onSubmit { UIApplication.shared.dismissKeyboard() }
            .accessibilityIdentifier("bugeye.search")
        if let focus { base.focused(focus) } else { base }
    }
}

struct BugeyeToggleStyle: ToggleStyle {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        HStack {
            configuration.label
            Spacer(minLength: Space.s8)
            ZStack(alignment: configuration.isOn ? .trailing : .leading) {
                Capsule().fill(configuration.isOn ? BugeyeTheme.accent : BugeyeTheme.borderStrong)
                    .frame(width: 52, height: 32).animation(Motion.ease(Motion.base), value: configuration.isOn)
                Circle().fill(BugeyeTheme.surface).frame(width: 24, height: 24).padding(4)
                    .animation(reduceMotion ? nil : Motion.snappy, value: configuration.isOn)
            }
            .frame(minWidth: 52, minHeight: Space.touch)
        }
        .contentShape(Rectangle())
        .onTapGesture {
            Haptics.tick()
            configuration.isOn.toggle()
        }
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
        .accessibilityValue(configuration.isOn ? "On" : "Off")
    }
}

/// A number or short text in an accent bubble.
struct CountBadge: View {
    let text: String
    var tone = BadgeTone.accent

    enum BadgeTone { case accent, danger }

    var body: some View {
        Text(text).font(.bugeye(.supportingStrong)).monospacedDigit()
            .foregroundColor(tone == .accent ? BugeyeTheme.onAccent : BugeyeTheme.dangerText)
            .padding(.horizontal, Space.s8).padding(.vertical, Space.s2)
            .background(tone == .accent ? BugeyeTheme.accent : BugeyeTheme.dangerSubtle, in: Capsule())
    }
}

/// A number on an icon, top-end, ringed in the surface colour. Hidden at 0.
struct CounterBadge: View {
    let count: Int

    var body: some View {
        if count > 0 {
            Text(count > 99 ? "99+" : "\(count)").font(.bugeye(.caption)).monospacedDigit()
                .foregroundColor(BugeyeTheme.onAccent)
                .padding(.horizontal, Space.s6).padding(.vertical, Space.s2).frame(minWidth: 16)
                .background(BugeyeTheme.accent, in: Capsule())
                .overlay(Capsule().stroke(BugeyeTheme.surface, lineWidth: 2))
        }
    }
}

struct Tag: View {
    enum Kind { case yellow, blue, purple, accent, neutral, outline, solid }

    let text: String
    var kind = Kind.neutral
    var symbol: String?

    var body: some View {
        HStack(spacing: Space.s4) {
            if let symbol { Image(systemName: symbol).font(.system(size: 12)) }
            Text(text).bugeyeType(.badge).textCase(.uppercase).lineLimit(1)
        }
        .foregroundColor(colors.text)
        .padding(.horizontal, Space.s10).padding(.vertical, Space.s4)
        .background(colors.fill, in: Capsule())
        .overlay(Capsule().stroke(kind == .outline ? BugeyeTheme.accentText : .clear, lineWidth: 1))
        .fixedSize()
    }

    private var colors: (fill: Color, text: Color) {
        switch kind {
        case .yellow: return (BugeyeTheme.Tone.amber.fill, BugeyeTheme.Tone.amber.ink)
        case .blue: return (BugeyeTheme.Tone.blue.fill, BugeyeTheme.Tone.blue.ink)
        case .purple:
            return (.dynamic(light: 0xEBD2F1, dark: 0x332F46), BugeyeTheme.Tone.violet.ink)
        case .accent: return (BugeyeTheme.accentSubtle, BugeyeTheme.accentText)
        case .neutral: return (.dynamic(light: 0xE5E1DA, dark: 0x34323F), BugeyeTheme.textPrimary)
        case .outline: return (BugeyeTheme.surface, BugeyeTheme.accentText)
        case .solid: return (BugeyeTheme.accentText, BugeyeTheme.surface)
        }
    }
}

struct StatusPill: View {
    enum Kind { case active, live, off }

    let text: String
    var kind = Kind.active

    var body: some View {
        HStack(spacing: Space.s6) {
            Circle().fill(dot).frame(width: 6, height: 6)
            Text(text).font(.bugeye(kind == .live ? .labelSmall : .supportingStrong))
                .textCase(kind == .live ? .uppercase : nil).foregroundColor(ink)
        }
        .padding(.horizontal, Space.s10).padding(.vertical, Space.s4)
        .background(fill, in: Capsule())
        .fixedSize()
    }

    private var dot: Color {
        switch kind {
        case .active: return BugeyeTheme.success
        case .live: return BugeyeTheme.danger
        case .off: return BugeyeTheme.borderStrong
        }
    }

    private var ink: Color {
        switch kind {
        case .active: return BugeyeTheme.successText
        case .live: return BugeyeTheme.dangerText
        case .off: return BugeyeTheme.textSecondary
        }
    }

    private var fill: Color {
        switch kind {
        case .active: return BugeyeTheme.successSubtle
        case .live: return .clear
        case .off: return BugeyeTheme.subtle
        }
    }
}

private struct Toast: ViewModifier {
    @Binding var text: String?

    func body(content: Content) -> some View {
        content.overlay(alignment: .bottom) {
            if let text {
                Text(text)
                    .font(.bugeye(.supportingStrong))
                    .foregroundColor(BugeyeTheme.inverse.on)
                    .padding(.horizontal, Space.s16).padding(.vertical, Space.s10)
                    .background(BugeyeTheme.inverse.fill, in: Capsule())
                    .padding(.bottom, Space.s24)
                    .transition(.opacity.combined(with: .move(edge: .bottom)))
                    .id(text)
                    .onAppear {
                        DispatchQueue.main.asyncAfter(deadline: .now() + 1.6) {
                            withAnimation(Motion.ease()) { self.text = nil }
                        }
                    }
                    .accessibilityAddTraits(.isStaticText)
            }
        }
        .animation(Motion.ease(), value: text)
    }
}

extension View {
    func bugeyeToast(_ text: Binding<String?>) -> some View { modifier(Toast(text: text)) }
}
