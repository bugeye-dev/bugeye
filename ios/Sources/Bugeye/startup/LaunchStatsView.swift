import SwiftUI

struct LaunchStatsView: View {
    @ObservedObject private var store = LaunchStats.shared
    @State private var expanded: Set<LaunchMetric> = []
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var confirmingClear = false

    var body: some View {
        ScreenScroll {
            ReadOnlyNotice(reason: store.readOnlyReason)
            Callout(
                symbol: "gauge.with.needle", tone: .violet, title: "Startup timing",
                message:
                    "Up to the last \(LaunchStats.maxSamples) launches per metric, with average. Best effort: compare builds on the same device, not across devices."
            )
            ForEach(LaunchMetric.allCases) { metric in
                card(metric)
            }
        }
        .bugeyeScreen(title: "Launch stats", subtitle: "Cold start, hot start") {
            BugeyeButton(title: "Clear", symbol: "trash", kind: .ghost, small: true) { confirmingClear = true }
                .disabled(store.samples.isEmpty)
        }
        .alert("Clear launch stats?", isPresented: $confirmingClear) {
            Button("Clear", role: .destructive) { store.clear() }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Removes every stored startup sample. Cannot be undone.")
        }
    }

    private func card(_ metric: LaunchMetric) -> some View {
        let list = store.samples[metric] ?? []
        return VStack(alignment: .leading, spacing: Space.s12) {
            VStack(alignment: .leading, spacing: Space.s2) {
                Text(metric.title).font(.bugeye(.bodyStrong)).foregroundColor(BugeyeTheme.textPrimary)
                Text(metric.subtitle).font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary)
            }

            if let latest = list.first {
                StatsStrip(
                    cells: [
                        .init(
                            value: formatDuration(ms: latest.durationMs),
                            label: latest.prewarmed ? "Latest, prewarmed" : "Latest"),
                        .init(
                            value: store.average(metric).map { formatDuration(ms: $0) } ?? "—",
                            label: "Avg over \(list.count)")
                    ], inCard: true)
                if list.count > 1 {
                    history(metric, older: Array(list.dropFirst()))
                } else {
                    Text("One launch so far. History appears after the next.")
                        .font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary)
                }
            } else {
                Text("No samples yet").font(.bugeye(.body)).foregroundColor(BugeyeTheme.textSecondary)
            }
        }
        .bugeyeCard()
    }

    @ViewBuilder
    private func history(_ metric: LaunchMetric, older: [LaunchSample]) -> some View {
        let isExpanded = expanded.contains(metric)
        Button {
            Disclosure.toggle(children: older.count, reduced: reduceMotion) {
                if isExpanded { expanded.remove(metric) } else { expanded.insert(metric) }
            }
        } label: {
            HStack(spacing: Space.s4) {
                DisclosureChevron(open: isExpanded, size: 11)
                Text(isExpanded ? "Hide history" : "Show history")
            }
            .font(.bugeye(.labelSmall))
            .foregroundColor(BugeyeTheme.accentText)
        }
        if isExpanded {
            ForEach(Array(older.enumerated()), id: \.offset) { index, sample in
                HStack {
                    Text("\(index + 1) launch\(index == 0 ? "" : "es") ago")
                    Spacer()
                    if sample.prewarmed {
                        Text("prewarmed").foregroundColor(BugeyeTheme.warningText)
                    }
                    Text(formatDuration(ms: sample.durationMs))
                }
                .font(.bugeye(.supporting).monospacedDigit())
                .foregroundColor(BugeyeTheme.textSecondary)
                .transition(.unfold(reduced: reduceMotion))
            }
        }
    }
}
