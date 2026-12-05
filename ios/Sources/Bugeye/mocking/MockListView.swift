import SwiftUI

struct MockListView: View {
    @ObservedObject private var store = MockBook.shared
    @State private var editorDraft: MockRule?

    var body: some View {
        List {
            Button(action: { editorDraft = MockRule(name: "", url: .init(value: ""), action: .respond(status: 200, headers: [MockHeader(name: "Content-Type", value: "application/json")], body: "{}")) }) {
                Label("Add rule", systemImage: "plus.circle.fill")
                    .font(.footnote.weight(.semibold))
                    .foregroundColor(BugeyeTheme.accent)
            }
            .listRowBackground(BugeyeTheme.background)

            Text("The first enabled rule that matches wins. Matching calls never reach the network, except Pass through rules, which only add latency. Rules survive restarts.")
                .font(.caption)
                .foregroundColor(BugeyeTheme.textSecondary)
                .listRowBackground(BugeyeTheme.background)

            if store.rules.isEmpty {
                Text("No mock rules. Create one here, or open a captured call and tap “Mock this call”.")
                    .font(.footnote)
                    .foregroundColor(BugeyeTheme.textSecondary)
                    .listRowBackground(BugeyeTheme.background)
            }

            ForEach(store.rules) { rule in
                MockRuleRow(rule: rule) {
                    editorDraft = rule
                }
                .listRowBackground(BugeyeTheme.background)
                .listRowSeparatorTint(BugeyeTheme.surfaceRaised)
            }
            .onDelete { offsets in
                store.delete(at: offsets)
            }
        }
        .listStyle(.plain)
        .sheet(item: $editorDraft) { draft in
            MockEditorView(rule: draft) { saved in
                store.upsert(saved)
            }
        }
    }
}

struct MockRuleRow: View {
    let rule: MockRule
    let onEdit: () -> Void
    @ObservedObject private var store = MockBook.shared

    var body: some View {
        HStack(spacing: 10) {
            Button(action: onEdit) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(rule.name.isEmpty ? "(unnamed rule)" : rule.name)
                        .font(.footnote.weight(.semibold))
                        .foregroundColor(BugeyeTheme.textPrimary)
                    HStack(spacing: 6) {
                        Text(rule.match.method?.uppercased() ?? "ANY")
                            .font(.caption2.weight(.bold))
                            .foregroundColor(BugeyeTheme.textSecondary)
                        Text(rule.match.url.type.rawValue)
                            .font(.caption2)
                            .foregroundColor(BugeyeTheme.textSecondary)
                        Text(rule.match.url.value)
                            .font(.caption2.monospaced())
                            .foregroundColor(BugeyeTheme.accent)
                            .lineLimit(1)
                    }
                    HStack(spacing: 6) {
                        Text(rule.outcomeSummary)
                            .font(.caption2.weight(.semibold))
                            .foregroundColor(BugeyeTheme.mockBadge)
                        if rule.delayMs > 0 {
                            Text("+\(rule.delayMs) ms")
                                .font(.caption2)
                                .foregroundColor(BugeyeTheme.textSecondary)
                        }
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            Toggle("", isOn: Binding(
                get: { rule.enabled },
                set: { store.setEnabled($0, for: rule.id) }
            ))
            .labelsHidden()
            .tint(BugeyeTheme.accent)
        }
        .padding(.vertical, 2)
    }
}
