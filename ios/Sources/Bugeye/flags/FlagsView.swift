import SwiftUI

struct FlagsView: View {
    @ObservedObject private var board = FlagBoard.shared

    var body: some View {
        ScreenScroll {
            ReadOnlyNotice(reason: board.readOnlyReason)
            if board.flags.isEmpty {
                EmptyState(
                    systemImage: "flag", title: "No flags registered",
                    message: "Register flags with Bugeye.registerFlags(_:) and they appear here.")
            } else {
                Text("Switch flags on for this device. Values are saved across restarts.")
                    .font(.bugeye(.body)).foregroundColor(BugeyeTheme.textSecondary)
                ForEach(board.flags) { flag in
                    flagCard(flag)
                }
                BugeyeButton(title: "Reset all to defaults", kind: .outline, small: true) { board.reset() }
                    .frame(maxWidth: .infinity)
            }
        }
        .bugeyeScreen(
            title: "Flags",
            subtitle:
                "\(board.flags.filter { board.isEnabled($0.key) }.count) of \(counted(board.flags.count, "flag")) on")
    }

    private func flagCard(_ flag: Flag) -> some View {
        VStack(alignment: .leading, spacing: Space.s6) {
            Toggle(
                isOn: Binding(
                    get: { board.isEnabled(flag.key) },
                    set: { board.set(flag.key, enabled: $0) })
            ) {
                Text(flag.title).font(.bugeye(.bodyStrong)).foregroundColor(BugeyeTheme.textPrimary)
            }
            .toggleStyle(BugeyeToggleStyle())
            if !flag.summary.isEmpty {
                Text(flag.summary).font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary)
            }
            if let note = flag.appliesWhen {
                Text(note).font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.warningText)
            }
        }
        .bugeyeCard()
        .accessibilityIdentifier("bugeye.flag.\(flag.key)")
    }
}
