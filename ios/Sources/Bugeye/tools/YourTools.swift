import SwiftUI

/// Home's group of the app's own tools: one box per section, three across.
struct YourToolsGroup: View {
    let sections: [ToolSection]

    @Environment(\.dynamicTypeSize) private var typeSize

    private static let tones: [BugeyeTheme.Tone] = [.violet, .amber, .blue, .green, .accent]

    static func tone(at index: Int) -> BugeyeTheme.Tone { tones[index % tones.count] }

    static func letter(of title: String) -> String {
        String(title.trimmingCharacters(in: .whitespacesAndNewlines).prefix(1)).uppercased()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: Space.s12) {
            SectionLabel("Your tools")
            SquareGrid(
                items: Array(sections.enumerated()), id: \.element.id, columns: typeSize.isAccessibilitySize ? 1 : 3
            ) { index, section in
                NavigationLink {
                    destination(section)
                } label: {
                    ToolSquare(
                        symbol: section.icon?.symbol ?? "", title: section.title,
                        tone: Self.tone(at: index),
                        letter: section.icon == nil ? Self.letter(of: section.title) : nil)
                }
                .buttonStyle(PressableStyle())
                .accessibilityLabel("\(section.title), \(counted(section.items.count, "tool"))")
                .accessibilityIdentifier("bugeye.yourTools.\(section.title)")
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
