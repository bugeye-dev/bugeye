import Combine
import SwiftUI

struct LiveEventsView: View {
    @ObservedObject private var store = SdkEventLog.shared
    @State private var sdk = ""
    @State private var query = ""
    @State private var frozen: [EventEntry]?
    @State private var showAutomatic = true
    @State private var selected: EventEntry?
    @State private var confirmingClear = false

    private var currentSdk: String { sdk.isEmpty ? (store.sdks.first ?? "") : sdk }

    private var live: [EventEntry] { store.records(for: currentSdk) }

    private var arrivedWhilePaused: Int {
        guard let frozen else { return 0 }
        guard let newestFrozen = frozen.first?.id else { return live.count }
        return live.prefix { $0.id != newestFrozen }.count
    }

    var body: some View {
        VStack(spacing: Space.s8) {
            if store.sdks.count > 1 {
                FilterChips(
                    items: store.sdks.map { .init(value: $0, title: $0, count: store.records(for: $0).count) },
                    selection: Binding(
                        get: { currentSdk },
                        set: {
                            sdk = $0; frozen = nil
                        }))
            }
            statusBar
            SearchField(text: $query, placeholder: "Search event or property").padding(.horizontal, Space.gutter)

            if frozen != nil, arrivedWhilePaused > 0 {
                Button {
                    frozen = nil
                } label: {
                    Callout(
                        symbol: "arrow.clockwise", tone: .accent, title: "\(counted(arrivedWhilePaused, "new event"))",
                        message: "Tap to resume")
                }
                .buttonStyle(.plain)
                .padding(.horizontal, Space.gutter)
            }

            LiveEventsList(
                sdk: currentSdk, query: query, showAutomatic: showAutomatic, frozen: frozen, selected: $selected
            )
            .id(currentSdk)
        }
        .bugeyeScreen(title: "Live events", subtitle: counted(live.count, "event"))
        .alert("Clear \(currentSdk) events?", isPresented: $confirmingClear) {
            Button("Clear", role: .destructive) {
                store.clear(currentSdk)
                frozen = nil
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Discards all \(counted(live.count, "captured event")). Nothing is unsent.")
        }
        .fullScreenCover(item: $selected) { record in
            CoverNavigation(
                onBack: { selected = nil },
                content: {
                    LiveEventDetailView(record: record)
                })
        }
    }

    private var statusBar: some View {
        HStack(spacing: Space.s8) {
            LiveDot(isLive: frozen == nil, pulse: live.first?.id)
            Text(frozen == nil ? "Live" : "Paused")
                .font(.bugeye(.supportingStrong))
                .foregroundColor(frozen == nil ? BugeyeTheme.successText : BugeyeTheme.warningText)
            // Re-evaluated every second so the rate stays current with no new events.
            TimelineView(.periodic(from: Date(), by: 1)) { context in
                let lastMinute = live.filter { context.date.timeIntervalSince($0.timestamp) <= 60 }.count
                Text("· \(lastMinute)/min")
                    .font(.bugeye(.supporting).monospacedDigit())
                    .foregroundColor(BugeyeTheme.textSecondary)
                    .lineLimit(1)
                    .fixedSize()
                    .accessibilityLabel("\(counted(lastMinute, "event")) in the last minute")
            }
            Spacer()
            if live.contains(where: { $0.isAutomatic }) {
                BugeyeButton(title: showAutomatic ? "Hide SDK" : "Show SDK", kind: .ghost, small: true) {
                    showAutomatic.toggle()
                }
            }
            BugeyeButton(
                title: frozen == nil ? "Pause" : "Resume", kind: .ghost, small: true, identifier: "bugeye.live.pause"
            ) {
                frozen = frozen == nil ? live : nil
            }
            BugeyeButton(title: "Clear", kind: .ghost, small: true) { confirmingClear = true }
                .disabled(live.isEmpty)
        }
        .padding(.horizontal, Space.gutter)
    }
}

/// The rows, arriving at most four times a second unless the user paused the list.
private struct LiveEventsList: View {
    let sdk: String
    let query: String
    let showAutomatic: Bool
    let frozen: [EventEntry]?
    @Binding var selected: EventEntry?
    @StateObject private var feed: LiveFeed<EventEntry>

    init(sdk: String, query: String, showAutomatic: Bool, frozen: [EventEntry]?, selected: Binding<EventEntry?>) {
        self.sdk = sdk
        self.query = query
        self.showAutomatic = showAutomatic
        self.frozen = frozen
        _selected = selected
        _feed = StateObject(
            wrappedValue: LiveFeed(
                SdkEventLog.shared.$eventsBySdk.map { $0[sdk] ?? [] }.eraseToAnyPublisher(),
                current: SdkEventLog.shared.records(for: sdk)))
    }

    private var shown: [EventEntry] {
        (frozen ?? feed.rows).filter { (showAutomatic || !$0.isAutomatic) && $0.matches(query: query) }
    }

    var body: some View {
        if shown.isEmpty {
            EmptyState(
                systemImage: "dot.radiowaves.left.and.right",
                title: query.isEmpty ? "Waiting for events" : "No matches",
                message: query.isEmpty
                    ? "Events logged with another source than app land here the moment they are queued."
                    : "Nothing matches “\(query)”.")
        } else {
            LiveScroll(rows: shown, batch: feed.batch) { visible in
                ListCard {
                    DividedRows(data: visible, inset: Space.s16) { record in
                        Button {
                            selected = record
                        } label: {
                            LiveEventRow(record: record).contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .transition(.opacity)
                        .accessibilityIdentifier("bugeye.live.event")
                    }
                }
                .padding(.horizontal, Space.gutter).padding(.bottom, Space.s24)
            }
        }
    }
}

/// Dims and returns once for each event that arrives; it never moves on its own.
struct LiveDot: View {
    let isLive: Bool
    /// The newest event: it changes with every arrival.
    var pulse: UUID?

    @State private var dimmed = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        Circle()
            .fill(isLive ? BugeyeTheme.success : BugeyeTheme.warning)
            .frame(width: 8, height: 8)
            .opacity(dimmed && isLive ? 0.35 : 1)
            .accessibilityHidden(true)
            .onChange(of: pulse) { _ in
                guard isLive, !reduceMotion else { return }
                withAnimation(Motion.fadeOut) { dimmed = true }
                DispatchQueue.main.asyncAfter(deadline: .now() + Motion.slow / 2) {
                    withAnimation(Motion.fadeIn) { dimmed = false }
                }
            }
    }
}

struct LiveEventRow: View {
    let record: EventEntry

    private static let timeFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "HH:mm:ss.SSS"
        return formatter
    }()

    var body: some View {
        HStack(spacing: Space.s8) {
            VStack(alignment: .leading, spacing: Space.s2) {
                Text(record.name).font(.bugeye(.bodyStrong)).foregroundColor(BugeyeTheme.textPrimary).lineLimit(1)
                Text(
                    "\(Self.timeFormatter.string(from: record.timestamp)) · \(counted(record.properties.count, "prop"))"
                )
                .font(.bugeye(.supporting)).monospacedDigit().foregroundColor(BugeyeTheme.textSecondary)
            }
            Spacer(minLength: Space.s4)
            if record.isAutomatic { Tag(text: "SDK", kind: .neutral) }
        }
        .padding(.horizontal, Space.s16).padding(.vertical, Space.s10).frame(minHeight: 58)
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }
}

struct LiveEventDetailView: View {
    let record: EventEntry
    @StateObject private var copier = Copier()

    private var event: EventEntry { record }

    var body: some View {
        ScreenScroll {
            InfoCard(
                rows: [
                    InfoItem(label: "Name", value: event.name, mono: true),
                    InfoItem(label: "Source", value: event.source + (event.isAutomatic ? " · fired by the SDK" : "")),
                    InfoItem(label: "Time", value: EventEntry.formatter.string(from: event.timestamp))
                ],
                copiedLabel: copier.copied
            ) { label, value in copier.copy(value, as: label) }

            CopyButton(label: "Copy JSON", kind: .outline, copied: copier.isCopied("json")) {
                copier.copy(record.json, as: "json")
            }

            SectionHeader(title: "Properties") { Text("\(event.properties.count)").monospacedDigit() }
            if event.properties.isEmpty {
                Text("None").font(.bugeye(.body)).foregroundColor(BugeyeTheme.textSecondary)
            } else {
                TypedValueList(pairs: event.properties.sorted { $0.key < $1.key })
            }

            if !event.meta.isEmpty {
                SectionHeader(title: "Meta") { Text("\(event.meta.count)").monospacedDigit() }
                TypedValueList(pairs: event.meta.sorted { $0.key < $1.key })
            }
        }
        .bugeyeScreen(title: event.name, subtitle: event.source)
    }
}
