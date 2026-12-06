import SwiftUI

struct EventsView: View {
    @ObservedObject private var store = EventLog.shared
    @State private var query = ""
    @State private var visibleCount = EventsView.pageSize
    @State private var selected: EventEntry?
    @State private var confirmingClear = false
    @State private var showingGlobalProperties = false

    private static let pageSize = 100

    private var filtered: [EventEntry] {
        store.records.filter { $0.matches(query: query) }
    }

    var body: some View {
        VStack(spacing: 0) {
            SearchField(text: $query, placeholder: "Search name, category, destination, property")
                .padding(.horizontal, Space.gutter)
            HStack {
                Text("\(filtered.count) of \(counted(store.records.count, "event"))")
                    .font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary).monospacedDigit()
                Spacer()
                BugeyeButton(title: "Clear", symbol: "trash", kind: .ghost, small: true) { confirmingClear = true }
                    .disabled(store.records.isEmpty)
            }
            .padding(.horizontal, Space.gutter).padding(.vertical, Space.s8)

            ScrollView {
                VStack(alignment: .leading, spacing: Space.s16) {
                    Button {
                        showingGlobalProperties = true
                    } label: {
                        HStack(spacing: Space.s12) {
                            IconTile(symbol: "globe", tone: .violet, radius: Radius.tile)
                            VStack(alignment: .leading, spacing: Space.s2) {
                                Text("Global properties").font(.bugeye(.bodyStrong))
                                    .foregroundColor(BugeyeTheme.textPrimary)
                                Text("Merged onto every event").font(.bugeye(.supporting))
                                    .foregroundColor(BugeyeTheme.textSecondary)
                            }
                            Spacer()
                            Image(systemName: "chevron.right").font(.system(size: 14, weight: .semibold))
                                .foregroundColor(BugeyeTheme.textTertiary)
                        }
                        .padding(Space.s12).frame(maxWidth: .infinity).cardBackground().contentShape(Rectangle())
                    }
                    .buttonStyle(PressableStyle())
                    .accessibilityIdentifier("bugeye.analytics.globalProperties")

                    if filtered.isEmpty {
                        EmptyState(
                            systemImage: "chart.bar.xaxis", title: query.isEmpty ? "No events yet" : "No matches",
                            message: query.isEmpty
                                ? "Use the app and its analytics events will appear here."
                                : "Nothing matches “\(query)”."
                        )
                        .frame(minHeight: 280)
                    } else {
                        ListCard {
                            DividedRows(data: Array(filtered.prefix(visibleCount)), inset: 60) { record in
                                Button {
                                    selected = record
                                } label: {
                                    EventRow(record: record).contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)
                                .accessibilityIdentifier("bugeye.analytics.event")
                            }
                        }
                    }
                    if filtered.count > visibleCount {
                        BugeyeButton(
                            title:
                                "Show \(min(Self.pageSize, filtered.count - visibleCount)) more of \(filtered.count)",
                            kind: .outline, small: true
                        ) { visibleCount += Self.pageSize }
                        .frame(maxWidth: .infinity)
                    }
                }
                .padding(.horizontal, Space.gutter).padding(.bottom, Space.s24)
            }
            .dismissesKeyboardOnScroll()
        }
        .onChange(of: query) { _ in visibleCount = Self.pageSize }
        .alert("Clear analytics events?", isPresented: $confirmingClear) {
            Button("Clear", role: .destructive) { store.clear() }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Discards all \(counted(store.records.count, "captured event")).")
        }
        // Covers, not NavigationLinks: events keep arriving and a rebuilt row pops a pushed screen.
        .fullScreenCover(item: $selected) { record in
            CoverNavigation(
                onBack: { selected = nil },
                content: {
                    EventDetailView(record: record)
                })
        }
        .fullScreenCover(isPresented: $showingGlobalProperties) {
            CoverNavigation(
                onBack: { showingGlobalProperties = false },
                content: {
                    GlobalPropertiesView()
                })
        }
    }
}

struct EventRow: View {
    let record: EventEntry

    private static let timeFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "HH:mm:ss"
        return formatter
    }()

    var body: some View {
        HStack(spacing: Space.s12) {
            IconTile(
                symbol: record.category == "screen" ? "rectangle.on.rectangle" : "bolt",
                tone: record.category == "screen" ? .blue : .green, radius: Radius.tile)
            VStack(alignment: .leading, spacing: Space.s2) {
                Text(record.name).font(.bugeye(.bodyStrong)).foregroundColor(BugeyeTheme.textPrimary).lineLimit(1)
                Text(
                    "\(record.category ?? "event") · \(Self.timeFormatter.string(from: record.timestamp)) · \(counted(record.properties.count, "prop"))"
                )
                .font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary).monospacedDigit().lineLimit(1)
            }
            Spacer(minLength: Space.s4)
            if record.deliveries.contains(where: { $0.status == .notSent }) {
                Tag(text: "Not sent", kind: .accent)
            }
        }
        .padding(.horizontal, Space.s12).padding(.vertical, Space.s10).frame(minHeight: 58)
        .accessibilityElement(children: .combine)
    }
}

struct EventDetailView: View {
    let record: EventEntry
    @State private var toast: String?

    private var event: EventEntry { record }

    var body: some View {
        ScreenScroll {
            InfoCard(
                rows: [
                    InfoItem(label: "Name", value: event.name, mono: true),
                    InfoItem(label: "Category", value: event.category ?? "event"),
                    InfoItem(label: "Time", value: EventEntry.formatter.string(from: event.timestamp))
                ]
            ) { copy($0, "Copied") }

            BugeyeButton(title: "Copy JSON", symbol: "doc.on.doc", kind: .outline, small: true) {
                copy(record.json, "Event JSON copied")
            }

            SectionHeader(title: "Delivery") { Text("\(event.deliveries.count)").monospacedDigit() }
            ForEach(event.deliveries, id: \.destination) { delivery in
                deliveryCard(delivery)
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

            Callout(
                symbol: "info.circle", tone: .violet, title: "Global properties",
                message: "The host merges them onto events after this point, so they may not be listed here.")
        }
        .bugeyeScreen(title: event.name, subtitle: event.category ?? "event")
        .bugeyeToast($toast)
    }

    private func copy(_ value: String, _ text: String) {
        UIPasteboard.general.string = value
        toast = text
    }

    private func deliveryCard(_ delivery: EventDelivery) -> some View {
        VStack(alignment: .leading, spacing: Space.s12) {
            HStack {
                Text(delivery.destination).font(.bugeye(.bodyStrong)).foregroundColor(BugeyeTheme.textPrimary)
                Spacer()
                StatusPill(text: Self.statusText(delivery.status), kind: delivery.status == .notSent ? .live : .active)
            }
            ForEach(delivery.notes, id: \.self) { note in
                Text(note).font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary)
            }
            if let sentName = delivery.sentName {
                Text("Sent as \(sentName)").font(.bugeye(.mono)).foregroundColor(BugeyeTheme.textSecondary)
            }
            if let sent = delivery.sentProperties {
                TypedValueList(pairs: sent.sorted { $0.key < $1.key })
            }
            if !delivery.droppedKeys.isEmpty {
                Text("Not received: \(delivery.droppedKeys.joined(separator: ", "))")
                    .font(.bugeye(.mono)).foregroundColor(BugeyeTheme.dangerText)
            }
        }
        .bugeyeCard()
    }

    private static func statusText(_ status: EventDelivery.Status) -> String {
        switch status {
        case .sent: return "Sent"
        case .sentWithChanges: return "Sent, changed"
        case .notSent: return "Not sent"
        }
    }
}

struct GlobalPropertiesView: View {
    @ObservedObject private var store = GlobalProperties.shared
    @State private var toast: String?

    var body: some View {
        ScreenScroll {
            Text("The properties the host app last reported through Bugeye.setGlobalProperties(_:).")
                .font(.bugeye(.body)).foregroundColor(BugeyeTheme.textSecondary)

            if let properties = store.values, !properties.isEmpty {
                BugeyeButton(title: "Copy JSON", symbol: "doc.on.doc", kind: .outline, small: true) {
                    UIPasteboard.general.string = Self.json(properties)
                    toast = "Global properties JSON copied"
                }
            }

            if let properties = store.values {
                SectionHeader(title: "Properties") { Text("\(properties.count)").monospacedDigit() }
                if properties.isEmpty {
                    Text("No global properties.").font(.bugeye(.body)).foregroundColor(BugeyeTheme.textSecondary)
                } else {
                    TypedValueList(pairs: properties.sorted { $0.key < $1.key })
                }
            } else {
                Banner(text: "The host app has not reported any global properties yet.", tone: .violet)
            }
        }
        .bugeyeScreen(title: "Global properties")
        .bugeyeToast($toast)
    }

    private static func json(_ properties: [String: EventValue]) -> String {
        EventsExporter(masked: true).json(properties: properties)
    }
}
