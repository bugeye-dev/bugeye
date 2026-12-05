import SwiftUI

struct LiveEventsView: View {
    @ObservedObject private var store = SdkEventLog.shared
    @State private var sdk = ""
    @State private var query = ""
    @State private var frozen: [SdkEvent]?
    @State private var showAutomatic = true
    @State private var selected: SdkEvent?
    @State private var confirmingClear = false

    private var currentSdk: String { sdk.isEmpty ? (store.sdks.first ?? "") : sdk }

    private var live: [SdkEvent] { store.records(for: currentSdk) }

    private var shown: [SdkEvent] {
        (frozen ?? live).filter { (showAutomatic || !$0.isAutomatic) && $0.matches(query: query) }
    }

    /// Events that arrived since Pause, shown as a count instead of moving the list.
    private var arrivedWhilePaused: Int {
        guard let frozen else { return 0 }
        guard let newestFrozen = frozen.first?.id else { return live.count }
        return live.prefix { $0.id != newestFrozen }.count
    }

    var body: some View {
        VStack(spacing: 0) {
            if store.sdks.count > 1 {
                SwiftUI.Picker("SDK", selection: Binding(get: { currentSdk }, set: { sdk = $0 })) {
                    ForEach(store.sdks, id: \.self) { name in
                        Text("\(name) (\(store.records(for: name).count))").tag(name)
                    }
                }
                .pickerStyle(.segmented)
                .padding(.horizontal, 16)
                .padding(.vertical, 8)
                .onChange(of: sdk) { _ in frozen = nil }
            }

            statusBar
            SearchField(text: $query, placeholder: "Search event or property")

            if frozen != nil, arrivedWhilePaused > 0 {
                Button { frozen = nil } label: {
                    Banner(text: "\(arrivedWhilePaused) new event\(arrivedWhilePaused == 1 ? "" : "s") — tap to resume",
                                   color: BugeyeTheme.accent)
                }
                .buttonStyle(.plain)
                .padding(.horizontal, 16)
                .padding(.bottom, 6)
            }

            if shown.isEmpty {
                EmptyState(systemImage: "dot.radiowaves.left.and.right",
                                   title: query.isEmpty ? "Waiting for events" : "No matches",
                                   message: query.isEmpty ? "Events passed to Bugeye.logSdkEvent(…) land here the moment they are queued." : "Nothing matches “\(query)”.")
            } else {
                List {
                    ForEach(shown) { record in
                        Button { selected = record } label: {
                            LiveEventRow(record: record)
                        }
                        .buttonStyle(.plain)
                        .listRowBackground(BugeyeTheme.background)
                        .listRowSeparatorTint(BugeyeTheme.surfaceRaised)
                        .accessibilityIdentifier("bugeye.live.event")
                    }
                }
                .listStyle(.plain)
            }
        }
        .bugeyeScreen(title: "Live events")
        .alert("Clear \(currentSdk) events?", isPresented: $confirmingClear) {
            Button("Clear", role: .destructive) {
                store.clear(currentSdk)
                frozen = nil
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Discards all \(live.count) captured events. Nothing is unsent.")
        }
        .fullScreenCover(item: $selected) { record in
            CoverNavigation(onBack: { selected = nil }, content: {
                LiveEventDetailView(record: record)
            })
        }
    }

    private var statusBar: some View {
        HStack(spacing: 10) {
            LiveDot(isLive: frozen == nil)
            Text(frozen == nil ? "Live" : "Paused")
                .font(.caption.weight(.semibold))
                .foregroundColor(frozen == nil ? BugeyeTheme.success : BugeyeTheme.warning)
            // Re-evaluated every second so the rate stays current with no new events.
            TimelineView(.periodic(from: Date(), by: 1)) { context in
                let lastMinute = live.filter { context.date.timeIntervalSince($0.timestamp) <= 60 }.count
                Text("· \(lastMinute)/min")
                    .font(.caption.monospacedDigit())
                    .foregroundColor(BugeyeTheme.textSecondary)
                    .lineLimit(1)
                    .fixedSize()
                    .accessibilityLabel("\(lastMinute) events in the last minute")
            }
            Spacer()
            if live.contains(where: { $0.isAutomatic }) {
                Button(showAutomatic ? "Hide SDK" : "Show SDK") { showAutomatic.toggle() }
                    .font(.caption.weight(.semibold))
                    .foregroundColor(BugeyeTheme.accent)
            }
            Button(frozen == nil ? "Pause" : "Resume") {
                frozen = frozen == nil ? live : nil
            }
            .font(.caption.weight(.semibold))
            .foregroundColor(BugeyeTheme.accent)
            .accessibilityIdentifier("bugeye.live.pause")
            Button("Clear") { confirmingClear = true }
                .font(.caption.weight(.semibold))
                .foregroundColor(live.isEmpty ? BugeyeTheme.textSecondary : BugeyeTheme.accent)
                .disabled(live.isEmpty)
        }
        .padding(.horizontal, 16)
        .padding(.bottom, 8)
    }
}

/// Pulses while live. Opacity is computed from the clock rather than with a repeating implicit
/// animation: started during the push transition, `repeatForever` also captured the dot's position
/// and kept replaying it, so the dot floated above the navigation bar.
struct LiveDot: View {
    let isLive: Bool

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 20, paused: !isLive)) { context in
            let phase = context.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 1.6) / 1.6
            Circle()
                .fill(isLive ? BugeyeTheme.success : BugeyeTheme.warning)
                .frame(width: 8, height: 8)
                .opacity(isLive ? 0.35 + 0.65 * abs(cos(phase * .pi)) : 1)
        }
        .frame(width: 8, height: 8)
        .accessibilityHidden(true)
    }
}

struct LiveEventRow: View {
    let record: SdkEvent

    private static let timeFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "HH:mm:ss.SSS"
        return formatter
    }()

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            HStack(spacing: 6) {
                Text(record.name)
                    .font(.footnote.weight(.semibold))
                    .foregroundColor(BugeyeTheme.textPrimary)
                    .lineLimit(1)
                if record.isAutomatic {
                    Text("SDK")
                        .font(.caption2.weight(.bold))
                        .foregroundColor(BugeyeTheme.burst)
                }
            }
            HStack(spacing: 6) {
                Text(Self.timeFormatter.string(from: record.timestamp))
                Text("· \(record.properties.count) props")
            }
            .font(.caption2.monospacedDigit())
            .foregroundColor(BugeyeTheme.textSecondary)
        }
        .padding(.vertical, 2)
    }
}

struct LiveEventDetailView: View {
    let record: SdkEvent
    @State private var toast: String?

    private var event: SdkEvent { record }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(event.name)
                        .font(.headline)
                        .foregroundColor(BugeyeTheme.textPrimary)
                        .textSelection(.enabled)
                    Text("\(event.sdk)\(event.isAutomatic ? " · fired by the SDK" : "") · \(SdkEvent.formatter.string(from: event.timestamp))")
                        .font(.caption)
                        .foregroundColor(BugeyeTheme.textSecondary)
                    if let distinctId = event.distinctId {
                        Text("distinct_id \(distinctId)")
                            .font(.caption.monospaced())
                            .foregroundColor(BugeyeTheme.textSecondary)
                            .textSelection(.enabled)
                    }
                }

                Button {
                    UIPasteboard.general.string = record.json
                    withAnimation { toast = "Event JSON copied" }
                } label: {
                    Label("Copy JSON", systemImage: "doc.on.doc")
                        .font(.footnote.weight(.semibold))
                        .foregroundColor(BugeyeTheme.accent)
                }

                ForEach(sections, id: \.title) { section in
                    SectionTitle("\(section.title) (\(section.pairs.count))")
                    if section.pairs.isEmpty {
                        Text("None")
                            .font(.footnote)
                            .foregroundColor(BugeyeTheme.textSecondary)
                    } else {
                        KeyValueList(pairs: section.pairs)
                    }
                }

            }
            .padding(16)
        }
        .bugeyeScreen(title: event.sdk)
        .bugeyeToast($toast)
    }

    private var sections: [(title: String, pairs: [(key: String, value: String)])] {
        event.groups.map { ($0, event.properties(in: $0)) }
    }
}
