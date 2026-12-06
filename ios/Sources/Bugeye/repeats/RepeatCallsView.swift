import SwiftUI

struct RepeatCallsView: View {
    @ObservedObject private var store = TrafficLog.shared
    @State private var expanded: Set<String> = []
    @State private var selected: SelectedExchange?

    private static let timeFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "HH:mm:ss.SSS"
        return formatter
    }()

    var body: some View {
        // Over the whole buffer, not the All Calls search, since a filter would hide half a burst.
        let groups = RepeatCallDetector.groups(in: store.transactions)
        VStack(spacing: 0) {
            if groups.isEmpty {
                EmptyState(
                    systemImage: "checkmark.seal",
                    title: "No duplicates detected",
                    message: "Every captured call so far hit a distinct endpoint.")
            } else {
                summary(groups)
                List {
                    ForEach(groups) { group in
                        groupRow(group)
                        if expanded.contains(group.key) {
                            ForEach(Array(group.calls.enumerated()), id: \.element.id) { index, call in
                                callRow(call, previous: index > 0 ? group.calls[index - 1] : nil)
                            }
                        }
                    }
                }
                .listStyle(.plain)
            }
        }
        .exchangeDetail($selected)
    }

    private func summary(_ groups: [RepeatGroup]) -> some View {
        let bursts = groups.filter(\.isBurst).count
        return HStack {
            Text("\(groups.count) endpoint\(groups.count == 1 ? "" : "s") called more than once")
                .foregroundColor(BugeyeTheme.textSecondary)
            if bursts > 0 {
                Text("· \(bursts) burst\(bursts == 1 ? "" : "s")")
                    .foregroundColor(BugeyeTheme.burst)
            }
            Spacer()
        }
        .font(.bugeye(.caption))
        .padding(.horizontal, 16)
        .padding(.bottom, 6)
    }

    private func groupRow(_ group: RepeatGroup) -> some View {
        Button {
            if expanded.contains(group.key) {
                expanded.remove(group.key)
            } else {
                expanded.insert(group.key)
            }
        } label: {
            HStack(alignment: .top, spacing: 10) {
                MethodBadge(method: group.method)
                VStack(alignment: .leading, spacing: 3) {
                    Text(group.path)
                        .font(.bugeye(.footnote, .medium))
                        .foregroundColor(BugeyeTheme.textPrimary)
                        .lineLimit(2)
                    HStack(spacing: 6) {
                        Text("\(group.calls.count) calls")
                            .foregroundColor(BugeyeTheme.textSecondary)
                        if group.isBurst {
                            Text("BURST")
                                .fontWeight(.bold)
                                .foregroundColor(BugeyeTheme.burst)
                        }
                    }
                    .font(.bugeye(.caption2))
                }
                Spacer(minLength: 4)
                Image(systemName: expanded.contains(group.key) ? "chevron.up" : "chevron.down")
                    .font(.bugeye(.caption))
                    .foregroundColor(BugeyeTheme.textSecondary)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .listRowBackground(BugeyeTheme.background)
        .listRowSeparatorTint(BugeyeTheme.surfaceRaised)
    }

    private func callRow(_ call: HttpExchange, previous: HttpExchange?) -> some View {
        Button {
            selected = SelectedExchange(id: call.id)
        } label: {
            HStack(spacing: 10) {
                Text(Self.timeFormatter.string(from: call.startedAt))
                    .foregroundColor(BugeyeTheme.textPrimary)
                if let previous {
                    let gapMs = Int(call.startedAt.timeIntervalSince(previous.startedAt) * 1000)
                    Text("+\(gapMs) ms")
                        .foregroundColor(
                            Double(gapMs) <= RepeatCallDetector.burstWindow * 1000
                                ? BugeyeTheme.burst : BugeyeTheme.textSecondary)
                }
                Spacer()
                Text(call.statusText)
                    .fontWeight(.bold)
                    .foregroundColor(BugeyeTheme.statusColor(for: call))
                if let duration = call.durationMs {
                    Text("\(duration) ms")
                        .foregroundColor(BugeyeTheme.textSecondary)
                }
            }
            .font(.bugeye(.caption).monospacedDigit())
            .padding(.leading, 62)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .listRowBackground(BugeyeTheme.surface)
        .listRowSeparatorTint(BugeyeTheme.surfaceRaised)
    }
}
