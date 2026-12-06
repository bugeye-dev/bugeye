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
                    .font(.footnote)
                    .foregroundColor(BugeyeTheme.textSecondary)
                    Spacer(minLength: 12)
                    Button("Clear") { confirmingClear = true }
                        .font(.caption.weight(.semibold))
                        .foregroundColor(store.samples.isEmpty ? BugeyeTheme.textSecondary : BugeyeTheme.accent)
                        .disabled(store.samples.isEmpty)
                }
                ForEach(LaunchMetric.allCases) { metric in
                    card(metric)
                }
            }
            .padding(16)
        }
        .bugeyeScreen(title: "Benchmarking")
        .alert("Clear benchmark history?", isPresented: $confirmingClear) {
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
                .font(.subheadline.weight(.semibold))
                .foregroundColor(BugeyeTheme.textPrimary)
            Text(metric.subtitle)
                .font(.caption)
                .foregroundColor(BugeyeTheme.textSecondary)

            if let latest = list.first {
                HStack(alignment: .firstTextBaseline, spacing: 10) {
                    Text("\(latest.durationMs) ms")
                        .font(.title2.weight(.bold).monospacedDigit())
                        .foregroundColor(BugeyeTheme.accent)
                    if latest.prewarmed {
                        Text("prewarmed")
                            .font(.caption2.weight(.bold))
                            .foregroundColor(BugeyeTheme.warning)
                    }
                    Spacer()
                    if let average = store.average(metric) {
                        Text("Avg over \(list.count): \(average) ms")
                            .font(.caption.monospacedDigit())
                            .foregroundColor(BugeyeTheme.textSecondary)
                    }
                }
                if list.count > 1 {
                    history(metric, older: Array(list.dropFirst()))
                } else {
                    Text("One launch so far. History appears after the next.")
                        .font(.caption)
                        .foregroundColor(BugeyeTheme.textSecondary)
                }
            } else {
                Text("No samples yet")
                    .font(.footnote)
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
                .font(.caption.weight(.semibold))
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
                .font(.caption.monospacedDigit())
                .foregroundColor(BugeyeTheme.textSecondary)
            }
        }
    }
}
