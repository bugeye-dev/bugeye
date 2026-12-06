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
            HStack {
                Text("\(filtered.count) of \(counted(store.records.count, "event"))")
                    .font(.bugeye(.caption))
                    .foregroundColor(BugeyeTheme.textSecondary)
                Spacer()
                Button("Clear") { confirmingClear = true }
                    .font(.bugeye(.caption, .semibold))
                    .foregroundColor(store.records.isEmpty ? BugeyeTheme.textSecondary : BugeyeTheme.accent)
                    .disabled(store.records.isEmpty)
            }
            .padding(.horizontal, 16)
            .padding(.bottom, 6)

            List {
                Button {
                    showingGlobalProperties = true
                } label: {
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Global properties")
                                .font(.bugeye(.footnote, .semibold))
                                .foregroundColor(BugeyeTheme.textPrimary)
                            Text("Properties merged onto every event")
                                .font(.bugeye(.caption2))
                                .foregroundColor(BugeyeTheme.textSecondary)
                        }
                        Spacer()
                        Image(systemName: "chevron.right")
                            .font(.bugeye(.caption))
                            .foregroundColor(BugeyeTheme.textSecondary)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .listRowBackground(BugeyeTheme.surface)
                .accessibilityIdentifier("bugeye.analytics.globalProperties")

                if filtered.isEmpty {
                    Text(
                        query.isEmpty
                            ? "No analytics events yet. Use the app and they will appear here."
                            : "Nothing matches “\(query)”."
                    )
                    .font(.bugeye(.footnote))
                    .foregroundColor(BugeyeTheme.textSecondary)
                    .listRowBackground(BugeyeTheme.background)
                }
                ForEach(filtered.prefix(visibleCount)) { record in
                    Button {
                        selected = record
                    } label: {
                        EventRow(record: record)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("bugeye.analytics.event")
                    .listRowBackground(BugeyeTheme.background)
                    .listRowSeparatorTint(BugeyeTheme.surfaceRaised)
                }
                if filtered.count > visibleCount {
                    Button {
                        visibleCount += Self.pageSize
                    } label: {
                        Text("Show \(min(Self.pageSize, filtered.count - visibleCount)) more of \(filtered.count)")
                            .font(.bugeye(.footnote, .semibold))
                            .foregroundColor(BugeyeTheme.accent)
                            .frame(maxWidth: .infinity)
                    }
                    .listRowBackground(BugeyeTheme.background)
                }
            }
            .listStyle(.plain)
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
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 8) {
                Text(record.category ?? "event")
                    .font(.bugeye(.caption2, .bold))
                    .foregroundColor(BugeyeTheme.kindColor(record.category))
                Text(record.name)
                    .font(.bugeye(.footnote, .medium))
                    .foregroundColor(BugeyeTheme.textPrimary)
                    .lineLimit(1)
            }
            HStack(spacing: 6) {
                Text(Self.timeFormatter.string(from: record.timestamp))
                    .foregroundColor(BugeyeTheme.textSecondary)
                ForEach(record.deliveries, id: \.destination) { delivery in
                    Text(delivery.destination)
                        .strikethrough(delivery.status == .notSent)
                        .foregroundColor(BugeyeTheme.deliveryColor(delivery.status))
                }
                Text("· \(counted(record.properties.count, "prop"))")
                    .foregroundColor(BugeyeTheme.textSecondary)
            }
            .font(.bugeye(.caption2))
            .lineLimit(1)
        }
        .padding(.vertical, 2)
    }
}

struct EventDetailView: View {
    let record: EventEntry
    @State private var toast: String?

    private var event: EventEntry { record }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(event.name)
                        .font(.bugeye(.headline))
                        .foregroundColor(BugeyeTheme.textPrimary)
                        .textSelection(.enabled)
                    Text(
                        [event.category ?? "event", EventEntry.formatter.string(from: event.timestamp)]
                            .joined(separator: "  ·  ")
                    )
                    .font(.bugeye(.caption))
                    .foregroundColor(BugeyeTheme.textSecondary)
                }

                Button {
                    UIPasteboard.general.string = record.json
                    showToast("Event JSON copied")
                } label: {
                    Label("Copy JSON", systemImage: "doc.on.doc")
                        .font(.bugeye(.footnote, .semibold))
                        .foregroundColor(BugeyeTheme.accent)
                }

                SectionTitle("Delivery (\(event.deliveries.count))")
                ForEach(event.deliveries, id: \.destination) { delivery in
                    deliveryCard(delivery)
                }

                SectionTitle("Properties (\(event.properties.count))")
                if event.properties.isEmpty {
                    Text("None")
                        .font(.bugeye(.footnote))
                        .foregroundColor(BugeyeTheme.textSecondary)
                } else {
                    TypedValueList(pairs: event.properties.sorted { $0.key < $1.key })
                }

                if !event.meta.isEmpty {
                    SectionTitle("Meta (\(event.meta.count))")
                    TypedValueList(pairs: event.meta.sorted { $0.key < $1.key })
                }

                Text(
                    "Global properties are merged onto events by the host after this point, so they may not be listed here — see Global properties."
                )
                .font(.bugeye(.caption))
                .foregroundColor(BugeyeTheme.textSecondary)
            }
            .padding(16)
        }
        .bugeyeScreen(title: "Event")
        .bugeyeToast($toast)
    }

    private func deliveryCard(_ delivery: EventDelivery) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text(delivery.destination)
                    .font(.bugeye(.footnote, .semibold))
                    .foregroundColor(BugeyeTheme.textPrimary)
                Spacer()
                Text(Self.statusText(delivery.status))
                    .font(.bugeye(.caption2, .bold))
                    .foregroundColor(BugeyeTheme.deliveryColor(delivery.status))
            }
            ForEach(delivery.notes, id: \.self) { note in
                Text(note)
                    .font(.bugeye(.caption))
                    .foregroundColor(BugeyeTheme.textSecondary)
            }
            if let sentName = delivery.sentName {
                Text("Sent as \(sentName)")
                    .font(.caption.monospaced())
                    .foregroundColor(BugeyeTheme.textSecondary)
            }
            if let sent = delivery.sentProperties {
                TypedValueList(pairs: sent.sorted { $0.key < $1.key })
            }
            if !delivery.droppedKeys.isEmpty {
                Text("Not received: \(delivery.droppedKeys.joined(separator: ", "))")
                    .font(.caption.monospaced())
                    .foregroundColor(BugeyeTheme.warning)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(10)
        .background(BugeyeTheme.surface)
        .cornerRadius(8)
    }

    private static func statusText(_ status: EventDelivery.Status) -> String {
        switch status {
        case .sent: return "SENT"
        case .sentWithChanges: return "SENT, CHANGED"
        case .notSent: return "NOT SENT"
        }
    }

    private func showToast(_ text: String) {
        withAnimation { toast = text }
    }
}

struct GlobalPropertiesView: View {
    @ObservedObject private var store = GlobalProperties.shared
    @State private var toast: String?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text("The properties the host app last reported through Bugeye.setGlobalProperties(_:).")
                    .font(.bugeye(.footnote))
                    .foregroundColor(BugeyeTheme.textSecondary)

                HStack(spacing: 18) {
                    if let properties = store.values, !properties.isEmpty {
                        Button {
                            UIPasteboard.general.string = Self.json(properties)
                            withAnimation { toast = "Global properties JSON copied" }
                        } label: {
                            Label("Copy JSON", systemImage: "doc.on.doc")
                        }
                    }
                }
                .font(.bugeye(.footnote, .semibold))
                .foregroundColor(BugeyeTheme.accent)

                if let properties = store.values {
                    SectionTitle("Properties (\(properties.count))")
                    if properties.isEmpty {
                        Text("No global properties.")
                            .font(.bugeye(.footnote))
                            .foregroundColor(BugeyeTheme.textSecondary)
                    } else {
                        TypedValueList(pairs: properties.sorted { $0.key < $1.key })
                    }
                } else {
                    Banner(text: "The host app has not reported any global properties yet.")
                }
            }
            .padding(16)
        }
        .bugeyeScreen(title: "Global properties")
        .bugeyeToast($toast)
    }

    private static func json(_ properties: [String: EventValue]) -> String {
        EventsExporter(masked: true).json(properties: properties)
    }
}

extension BugeyeTheme {
    static func kindColor(_ category: String?) -> Color {
        switch category {
        case "screen": return Color.mint
        default: return success
        }
    }

    static func deliveryColor(_ status: EventDelivery.Status) -> Color {
        switch status {
        case .sent: return success
        case .sentWithChanges: return warning
        case .notSent: return error
        }
    }
}
