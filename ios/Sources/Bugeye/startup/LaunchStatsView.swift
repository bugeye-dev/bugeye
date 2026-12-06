import SwiftUI

struct LaunchStatsView: View {
    @ObservedObject private var store = LaunchStats.shared
    @State private var expanded: Set<LaunchMetric> = []
    @State private var confirmingClear = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                ReadOnlyNotice(reason: store.readOnlyReason)
                HStack(alignment: .top) {
                    Text(
                        "Startup timing — up to the last \(LaunchStats.maxSamples) launches per metric, with average. Best effort: compare builds on the same device, not across devices."
                    )
                    .font(.bugeye(.footnote))
                    .foregroundColor(BugeyeTheme.textSecondary)
                    Spacer(minLength: 12)
                    Button("Clear") { confirmingClear = true }
                        .font(.bugeye(.caption, .semibold))
                        .foregroundColor(store.samples.isEmpty ? BugeyeTheme.textSecondary : BugeyeTheme.accent)
                        .disabled(store.samples.isEmpty)
                }
                ForEach(LaunchMetric.allCases) { metric in
                    card(metric)
                }
            }
            .padding(16)
        }
        .bugeyeScreen(title: "Launch stats")
        .alert("Clear launch stats?", isPresented: $confirmingClear) {
            Button("Clear", role: .destructive) { store.clear() }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Removes every stored startup sample. Cannot be undone.")
        }
    }

    private func card(_ metric: LaunchMetric) -> some View {
        let list = store.samples[metric] ?? []
        return VStack(alignment: .leading, spacing: 8) {
            Text(metric.title)
                .font(.bugeye(.subheadline, .semibold))
                .foregroundColor(BugeyeTheme.textPrimary)
            Text(metric.subtitle)
                .font(.bugeye(.caption))
                .foregroundColor(BugeyeTheme.textSecondary)

            if let latest = list.first {
                HStack(alignment: .firstTextBaseline, spacing: 10) {
                    Text("\(latest.durationMs) ms")
                        .font(.bugeye(.title2, .bold).monospacedDigit())
                        .foregroundColor(BugeyeTheme.accent)
                    if latest.prewarmed {
                        Text("prewarmed")
                            .font(.bugeye(.caption2, .bold))
                            .foregroundColor(BugeyeTheme.warning)
                    }
                    Spacer()
                    if let average = store.average(metric) {
                        Text("Avg over \(list.count): \(average) ms")
                            .font(.bugeye(.caption).monospacedDigit())
                            .foregroundColor(BugeyeTheme.textSecondary)
                    }
                }
                if list.count > 1 {
                    history(metric, older: Array(list.dropFirst()))
                } else {
                    Text("One launch so far. History appears after the next.")
                        .font(.bugeye(.caption))
                        .foregroundColor(BugeyeTheme.textSecondary)
                }
            } else {
                Text("No samples yet")
                    .font(.bugeye(.footnote))
                    .foregroundColor(BugeyeTheme.textSecondary)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(16)
        .background(BugeyeTheme.surface)
        .cornerRadius(12)
    }

    @ViewBuilder
    private func history(_ metric: LaunchMetric, older: [LaunchSample]) -> some View {
        let isExpanded = expanded.contains(metric)
        Button {
            if isExpanded { expanded.remove(metric) } else { expanded.insert(metric) }
        } label: {
            Label(isExpanded ? "Hide history" : "Show history", systemImage: isExpanded ? "chevron.up" : "chevron.down")
                .font(.bugeye(.caption, .semibold))
                .foregroundColor(BugeyeTheme.accent)
        }
        if isExpanded {
            ForEach(Array(older.enumerated()), id: \.offset) { index, sample in
                HStack {
                    Text("\(index + 1) launch\(index == 0 ? "" : "es") ago")
                    Spacer()
                    if sample.prewarmed {
                        Text("prewarmed").foregroundColor(BugeyeTheme.warning)
                    }
                    Text("\(sample.durationMs) ms")
                }
                .font(.bugeye(.caption).monospacedDigit())
                .foregroundColor(BugeyeTheme.textSecondary)
            }
        }
    }
}
