import SwiftUI

struct RepeatCallsView: View {
    @ObservedObject private var store = TrafficLog.shared
    @State private var expanded: Set<String> = []
    @State private var selected: SelectedExchange?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private static let timeFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "HH:mm:ss.SSS"
        return formatter
    }()

    var body: some View {
        // Over the whole buffer, not a search, since a filter would hide half a burst.
        let groups = RepeatCallDetector.groups(in: store.transactions)
        Group {
            if groups.isEmpty {
                EmptyState(
                    systemImage: "checkmark.seal", title: "No duplicates detected",
                    message: "Every captured call so far hit a distinct endpoint.")
            } else {
                ScrollView {
                    VStack(alignment: .leading, spacing: Space.s16) {
                        summary(groups)
                        ListCard {
                            DividedRows(data: groups, inset: 0) { group in
                                VStack(spacing: 0) {
                                    groupRow(group)
                                    if expanded.contains(group.key) {
                                        VStack(spacing: 0) {
                                            ForEach(Array(group.calls.enumerated()), id: \.element.id) { index, call in
                                                callRow(call, previous: index > 0 ? group.calls[index - 1] : nil)
                                            }
                                        }
                                        .padding(.bottom, Space.s8)
                                        .transition(.unfold(reduced: reduceMotion))
                                    }
                                }
                            }
                        }
                    }
                    .padding(.horizontal, Space.gutter).padding(.bottom, Space.s24)
                }
            }
        }
        .exchangeDetail($selected)
    }

    private func summary(_ groups: [RepeatGroup]) -> some View {
        let bursts = groups.filter(\.isBurst).count
        return Callout(
            symbol: "repeat", tone: bursts > 0 ? .amber : .violet,
            title: "\(counted(groups.count, "endpoint")) called more than once",
            message: bursts > 0 ? counted(bursts, "burst") + " within a second" : nil)
    }

    private func groupRow(_ group: RepeatGroup) -> some View {
        Button {
            Disclosure.toggle(children: group.calls.count, reduced: reduceMotion) {
                if expanded.contains(group.key) {
                    expanded.remove(group.key)
                } else {
                    expanded.insert(group.key)
                }
            }
        } label: {
            HStack(spacing: Space.s12) {
                VStack(alignment: .leading, spacing: Space.s2) {
                    Text(group.path).font(.bugeye(.bodyStrong)).foregroundColor(BugeyeTheme.textPrimary).lineLimit(2)
                    Text("\(group.method) · \(counted(group.calls.count, "call"))" + (group.isBurst ? " · burst" : ""))
                        .font(.bugeye(.supporting)).foregroundColor(
                            group.isBurst ? BugeyeTheme.warningText : BugeyeTheme.textSecondary)
                }
                Spacer(minLength: Space.s4)
                DisclosureChevron(open: expanded.contains(group.key)).foregroundColor(BugeyeTheme.textTertiary)
            }
            .padding(.horizontal, Space.s16).padding(.vertical, Space.s12)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func callRow(_ call: HttpExchange, previous: HttpExchange?) -> some View {
        Button {
            selected = SelectedExchange(id: call.id)
        } label: {
            HStack(spacing: Space.s12) {
                Text(Self.timeFormatter.string(from: call.startedAt)).foregroundColor(BugeyeTheme.textPrimary)
                if let previous {
                    let gapMs = Int(call.startedAt.timeIntervalSince(previous.startedAt) * 1000)
                    Text("+" + formatDuration(ms: gapMs))
                        .foregroundColor(
                            Double(gapMs) <= RepeatCallDetector.burstWindow * 1000
                                ? BugeyeTheme.warningText : BugeyeTheme.textSecondary)
                }
                Spacer()
                Text(call.statusText).fontWeight(.bold).foregroundColor(BugeyeTheme.statusColor(for: call))
            }
            .font(.bugeye(.supporting)).monospacedDigit()
            .padding(.horizontal, Space.s16).padding(.vertical, Space.s6)
            .background(BugeyeTheme.subtle.opacity(0.5))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}
