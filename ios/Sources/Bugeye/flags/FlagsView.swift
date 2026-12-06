import SwiftUI

struct FlagsView: View {
    @ObservedObject private var board = FlagBoard.shared

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                ReadOnlyNotice(reason: board.readOnlyReason)
                Text("Switch flags on for this device. Values are saved across restarts.")
                    .font(.bugeye(.footnote))
                    .foregroundColor(BugeyeTheme.textSecondary)
                if board.flags.isEmpty {
                    EmptyState(
                        systemImage: "flag",
                        title: "No flags registered",
                        message: "Register flags with Bugeye.registerFlags(_:) and they appear here.")
                }
                ForEach(board.flags) { flag in
                    flagCard(flag)
                }
                if !board.flags.isEmpty {
                    Button("Reset all to defaults") { board.reset() }
                        .font(.bugeye(.footnote, .semibold))
                        .foregroundColor(BugeyeTheme.accent)
                }
            }
            .padding(16)
        }
        .bugeyeScreen(title: "Flags")
    }

    private func flagCard(_ flag: Flag) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Toggle(
                isOn: Binding(
                    get: { board.isEnabled(flag.key) },
                    set: { board.set(flag.key, enabled: $0) })
            ) {
                Text(flag.title)
                    .font(.bugeye(.subheadline, .semibold))
                    .foregroundColor(BugeyeTheme.textPrimary)
            }
            .tint(BugeyeTheme.accent)
            if !flag.summary.isEmpty {
                Text(flag.summary)
                    .font(.bugeye(.caption))
                    .foregroundColor(BugeyeTheme.textSecondary)
            }
            if let note = flag.appliesWhen {
                Text(note)
                    .font(.bugeye(.caption2))
                    .foregroundColor(BugeyeTheme.warning)
            }
        }
        .padding(16)
        .background(BugeyeTheme.surface)
        .cornerRadius(12)
        .accessibilityIdentifier("bugeye.flag.\(flag.key)")
    }
}
