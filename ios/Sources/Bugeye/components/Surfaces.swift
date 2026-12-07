import SwiftUI

/// A white surface at radius 16. In light it floats on a soft shadow, in dark it takes a hairline.
struct CardBackground: ViewModifier {
    var radius: CGFloat = Radius.md
    @Environment(\.colorScheme) private var scheme

    func body(content: Content) -> some View {
        content
            .background(BugeyeTheme.surface, in: RoundedRectangle(cornerRadius: radius, style: .continuous))
            .overlay {
                if scheme == .dark {
                    RoundedRectangle(cornerRadius: radius, style: .continuous).stroke(BugeyeTheme.border, lineWidth: 1)
                }
            }
            .bugeyeShadow(.soft)
    }
}

extension View {
    /// The design system's card: surface, radius 16, padding 16 by default.
    func bugeyeCard(padding: CGFloat = Space.s16) -> some View {
        frame(maxWidth: .infinity, alignment: .leading)
            .padding(padding)
            .modifier(CardBackground())
    }

    func cardBackground(radius: CGFloat = Radius.md) -> some View { modifier(CardBackground(radius: radius)) }
}

struct HairlineDivider: View {
    var inset: CGFloat = 0

    var body: some View {
        Rectangle().fill(BugeyeTheme.border).frame(height: 1).padding(.leading, inset)
    }
}

/// A card whose rows are split by hairlines.
struct ListCard<Content: View>: View {
    var dividerInset: CGFloat = Space.s16
    @ViewBuilder let content: () -> Content

    var body: some View {
        VStack(spacing: 0) { content() }
            .frame(maxWidth: .infinity)
            .cardBackground()
    }
}

/// Splits its children with hairlines: use it inside a `ListCard`.
struct DividedRows<Data: RandomAccessCollection, Row: View>: View where Data.Element: Identifiable {
    let data: Data
    var inset: CGFloat = Space.s16
    @ViewBuilder let row: (Data.Element) -> Row

    var body: some View {
        ForEach(Array(data.enumerated()), id: \.element.id) { index, element in
            if index > 0 { HairlineDivider(inset: inset) }
            row(element)
        }
    }
}

/// Presses sink to at most 3 %, on a snappy spring. Reduced Motion keeps the colour change only.
struct PressableStyle: ButtonStyle {
    var scale: CGFloat = 0.97
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed && !reduceMotion ? scale : 1)
            .opacity(configuration.isPressed ? 0.85 : 1)
            .animation(Motion.snappy, value: configuration.isPressed)
    }
}

struct SectionHeader<Trailing: View>: View {
    var eyebrow: String?
    let title: String
    @ViewBuilder var trailing: () -> Trailing

    /// The trailing control drops below the title when both don't fit on one line.
    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(alignment: .center) {
                titles
                Spacer(minLength: Space.s8)
                trailingContent
            }
            VStack(alignment: .leading, spacing: Space.s8) {
                titles.fixedSize(horizontal: false, vertical: true)
                trailingContent
            }
        }
    }

    private var titles: some View {
        VStack(alignment: .leading, spacing: Space.s4) {
            if let eyebrow {
                Text(eyebrow).bugeyeType(.overline).textCase(.uppercase).foregroundColor(BugeyeTheme.accentText)
            }
            Text(title).font(.bugeye(.titleLarge)).foregroundColor(BugeyeTheme.textPrimary)
                .accessibilityAddTraits(.isHeader)
        }
    }

    private var trailingContent: some View {
        trailing().font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary)
    }
}

extension SectionHeader where Trailing == EmptyView {
    init(eyebrow: String? = nil, _ title: String) {
        self.init(eyebrow: eyebrow, title: title, trailing: { EmptyView() })
    }

    init(eyebrow: String? = nil, title: String) {
        self.init(eyebrow: eyebrow, title: title, trailing: { EmptyView() })
    }
}

/// A quiet label above a group of rows.
struct SectionLabel: View {
    let text: String

    init(_ text: String) { self.text = text }

    var body: some View {
        Text(text).font(.bugeye(.supportingStrong)).foregroundColor(BugeyeTheme.textSecondary)
            .accessibilityAddTraits(.isHeader)
    }
}

struct FooterBar<Content: View>: View {
    @ViewBuilder let content: () -> Content
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        HStack(spacing: Space.s12) { content() }
            .padding(.top, Space.s12).padding(.horizontal, Space.s16).padding(.bottom, Space.s12)
            .frame(maxWidth: .infinity)
            .background(BugeyeTheme.surface.ignoresSafeArea(edges: .bottom))
            .overlay(alignment: .top) {
                if scheme == .dark { HairlineDivider() }
            }
            .bugeyeShadow(.raised)
    }
}

/// A numbered step: a dot, the title and an optional hint, then its fields.
struct StepCard<Content: View>: View {
    let number: Int
    let title: String
    var hint: String?
    @ViewBuilder let content: () -> Content

    var body: some View {
        VStack(alignment: .leading, spacing: Space.s12) {
            VStack(alignment: .leading, spacing: Space.s2) {
                HStack(spacing: Space.s10) {
                    Text("\(number)").font(.bugeye(.supportingStrong)).foregroundColor(BugeyeTheme.Tone.violet.ink)
                        .frame(width: 24, height: 24).background(BugeyeTheme.Tone.violet.fill, in: Circle())
                        .accessibilityHidden(true)
                    Text(title).font(.bugeye(.bodyStrong)).foregroundColor(BugeyeTheme.textPrimary)
                        .accessibilityAddTraits(.isHeader)
                }
                if let hint {
                    Text(hint).font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary)
                        .padding(.leading, 34)
                }
            }
            content()
        }
        .bugeyeCard()
    }
}

/// A labelled field in a step.
struct FieldGroup<Accessory: View, Content: View>: View {
    let label: String
    @ViewBuilder var accessory: () -> Accessory
    @ViewBuilder let content: () -> Content

    var body: some View {
        VStack(alignment: .leading, spacing: Space.s6) {
            HStack(spacing: Space.s8) {
                Text(label).font(.bugeye(.supportingStrong)).foregroundColor(BugeyeTheme.textSecondary)
                Spacer()
                accessory()
            }
            content()
        }
    }
}
