import SwiftUI
import UIKit

/// Home's header: the app's icon and name, version and bundle id, then build, device and system.
struct AppHeader: View {
    let name: String
    let version: String
    let bundleId: String
    let icon: UIImage?
    let facts: [(label: String, value: String)]

    static let iconSize: CGFloat = 60
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        VStack(alignment: .leading, spacing: Space.s20) {
            HStack(spacing: Space.s16) {
                AppIconView(name: name, icon: icon)
                VStack(alignment: .leading, spacing: Space.s2) {
                    Text(name).font(.bugeye(.pageTitle)).foregroundColor(BugeyeTheme.textPrimary).lineLimit(2)
                    Text(version).font(.bugeye(.body)).monospacedDigit().foregroundColor(BugeyeTheme.textSecondary)
                        .lineLimit(1)
                    Text(bundleId).font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary)
                        .lineLimit(1).truncationMode(.middle)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            if typeSize.isAccessibilitySize { stackedFacts } else { factStrip }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }

    /// One fact per line at accessibility sizes, so no word breaks.
    private var stackedFacts: some View {
        VStack(alignment: .leading, spacing: Space.s4) {
            ForEach(Array(facts.enumerated()), id: \.offset) { _, fact in
                HStack(alignment: .firstTextBaseline, spacing: Space.s8) {
                    Text(fact.label).font(.bugeye(.body)).foregroundColor(BugeyeTheme.textSecondary).lineLimit(1)
                    Text(fact.value).font(.bugeye(.bodyStrong)).foregroundColor(BugeyeTheme.textPrimary)
                }
            }
        }
    }

    private var factStrip: some View {
        HStack(alignment: .top, spacing: 0) {
            ForEach(Array(facts.enumerated()), id: \.offset) { index, fact in
                if index > 0 {
                    Rectangle().fill(BugeyeTheme.border).frame(width: 1).padding(.vertical, Space.s6)
                }
                VStack(spacing: Space.s2) {
                    Text(fact.label).bugeyeType(.overline).textCase(.uppercase)
                        .foregroundColor(BugeyeTheme.textSecondary).lineLimit(1)
                    Text(fact.value).font(.bugeye(.bodyStrong)).foregroundColor(BugeyeTheme.textPrimary)
                        .multilineTextAlignment(.center).lineLimit(2)
                }
                .frame(maxWidth: .infinity).padding(.horizontal, Space.s8)
            }
        }
        .fixedSize(horizontal: false, vertical: true)
    }

    /// The last of `CFBundleIconFiles` is the largest; nil when the app ships no icon.
    static func primaryIcon(bundle: Bundle = .main) -> UIImage? {
        let icons = bundle.infoDictionary?["CFBundleIcons"] as? [String: Any]
        let primary = icons?["CFBundlePrimaryIcon"] as? [String: Any]
        guard let file = (primary?["CFBundleIconFiles"] as? [String])?.last else { return nil }
        return UIImage(named: file, in: bundle, with: nil)
    }
}

/// The icon on continuous corners with the card's depth; the initials stand in when there is no icon.
private struct AppIconView: View {
    let name: String
    let icon: UIImage?
    @Environment(\.colorScheme) private var scheme

    private static let shape = RoundedRectangle(cornerRadius: 14, style: .continuous)

    var body: some View {
        face
            .frame(width: AppHeader.iconSize, height: AppHeader.iconSize)
            .clipShape(Self.shape)
            .overlay(Self.shape.stroke(BugeyeTheme.border, lineWidth: 1).opacity(scheme == .dark ? 1 : 0))
            .background(Self.shape.fill(BugeyeTheme.canvas).bugeyeShadow(.e1).bugeyeShadow(.soft))
            .accessibilityHidden(true)
    }

    @ViewBuilder
    private var face: some View {
        if let icon {
            Image(uiImage: icon).resizable().interpolation(.high).scaledToFill()
        } else {
            Text(String(name.first.map { Character($0.uppercased()) } ?? "B"))
                .font(.bugeye(.pageTitle)).foregroundColor(BugeyeTheme.onAccent)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(BugeyeTheme.accent)
        }
    }
}
