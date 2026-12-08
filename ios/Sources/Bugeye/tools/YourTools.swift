import SwiftUI

/// Home's group of the app's own tools: one row per section.
struct YourToolsGroup: View {
    let sections: [ToolSection]

    var body: some View {
        VStack(alignment: .leading, spacing: Space.s12) {
            SectionLabel("Your tools")
            ListCard {
                DividedRows(data: sections) { section in
                    NavigationLink {
                        destination(section)
                    } label: {
                        SectionRow(section: section)
                    }
                    .buttonStyle(PressableStyle())
                    .accessibilityIdentifier("bugeye.yourTools.\(section.title)")
                }
            }
        }
    }

    @ViewBuilder
    private func destination(_ section: ToolSection) -> some View {
        if let screen = section.soleScreen {
            ToolScreenView(id: screen.id)
        } else {
            ToolSectionView(title: section.title)
        }
    }
}

private struct SectionRow: View {
    let section: ToolSection

    var body: some View {
        HStack(spacing: Space.s12) {
            VStack(alignment: .leading, spacing: Space.s2) {
                ToolTitle(text: section.title)
                Text(counted(section.items.count, "tool")).font(.bugeye(.supporting))
                    .foregroundColor(BugeyeTheme.textSecondary)
            }
            Spacer(minLength: 0)
            Image(systemName: "chevron.right").font(.system(size: 13, weight: .semibold))
                .foregroundColor(BugeyeTheme.textTertiary).accessibilityHidden(true)
        }
        .padding(.horizontal, Space.s16).padding(.vertical, Space.s12)
        .frame(maxWidth: .infinity, minHeight: Space.touch, alignment: .leading)
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
    }
}
