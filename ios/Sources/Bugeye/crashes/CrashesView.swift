import SwiftUI

struct LogsHubView: View {
    private enum Tab: Hashable { case analytics, exceptions }

    @State private var tab = Tab.analytics

    var body: some View {
        VStack(spacing: 0) {
            SwiftUI.Picker("Log", selection: $tab) {
                Text("Analytics").tag(Tab.analytics)
                Text("Exceptions").tag(Tab.exceptions)
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, 16)
            .padding(.vertical, 8)

            switch tab {
            case .analytics: EventsView()
            case .exceptions: CrashListView()
            }
        }
        .bugeyeScreen(title: "Logs")
    }
}

struct CrashListView: View {
    @ObservedObject private var store = CrashLog.shared
    @State private var query = ""
    @State private var selected: CrashEntry?
    @State private var confirmingClear = false
    @State private var showingScope = false

    private var filtered: [CrashEntry] {
        store.records.filter { $0.matches(query: query) }
    }

    var body: some View {
        VStack(spacing: 0) {
            SearchField(text: $query, placeholder: "Search type, message, outcome")
            HStack {
                Text("\(filtered.count) of \(counted(store.records.count, "entry", many: "entries")) · persisted")
                    .font(.bugeye(.caption))
                    .foregroundColor(BugeyeTheme.textSecondary)
                Button {
                    showingScope.toggle()
                } label: {
                    Image(systemName: "info.circle")
                        .font(.bugeye(.caption))
                        .foregroundColor(BugeyeTheme.accent)
                }
                .accessibilityLabel("What is captured")
                Spacer()
                Button("Clear") { confirmingClear = true }
                    .font(.bugeye(.caption, .semibold))
                    .foregroundColor(store.records.isEmpty ? BugeyeTheme.textSecondary : BugeyeTheme.accent)
                    .disabled(store.records.isEmpty)
            }
            .padding(.horizontal, 16)
            .padding(.bottom, 6)

            ReadOnlyNotice(reason: store.readOnlyReason)
                .padding(.horizontal, 16)
                .padding(.bottom, 6)

            if showingScope || store.records.isEmpty {
                Banner(text: Self.scopeNote, color: BugeyeTheme.textSecondary)
                    .padding(.horizontal, 16)
                    .padding(.bottom, 6)
            }

            if filtered.isEmpty {
                EmptyState(
                    systemImage: "checkmark.shield",
                    title: query.isEmpty ? "No exceptions recorded" : "No matches",
                    message: query.isEmpty
                        ? "Crashes, hangs and failed calls land here and survive restarts."
                        : "Nothing matches “\(query)”.")
            } else {
                List {
                    ForEach(filtered) { record in
                        Button {
                            selected = record
                        } label: {
                            CrashRow(record: record)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .listRowBackground(BugeyeTheme.background)
                        .listRowSeparatorTint(BugeyeTheme.surfaceRaised)
                    }
                }
                .listStyle(.plain)
                .dismissesKeyboardOnScroll()
            }
        }
        .alert("Clear exceptions?", isPresented: $confirmingClear) {
            Button("Clear", role: .destructive) { store.clear() }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text(
                "Discards all \(counted(store.records.count, "entry", many: "entries")) and deletes the file they are persisted in. This is the one log that survives restarts."
            )
        }
        .fullScreenCover(item: $selected) { record in
            CoverNavigation(
                onBack: { selected = nil },
                content: {
                    CrashDetailView(record: record)
                })
        }
    }

    static let scopeNote = """
        Captured on iOS: uncaught Objective-C exceptions (saved before the app dies), freezes of 250 ms \
        or more with the main thread's stack (caught live), sessions that died in the foreground with no \
        clean exit (detected on the next launch), crashes and hangs that MetricKit reports on the next \
        launch (real devices only, not the simulator), and failed network calls as breadcrumbs. A Swift crash such as a force-unwrap or fatalError cannot be caught \
        while it happens; it shows up here through MetricKit after the relaunch.
        """
}

struct CrashRow: View {
    let record: CrashEntry

    private static let timeFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "HH:mm:ss"
        return formatter
    }()

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            HStack(spacing: 8) {
                Text(record.kind.rawValue)
                    .font(.bugeye(.caption2, .bold))
                    .foregroundColor(BugeyeTheme.outcomeColor(record.kind))
                Text(record.type)
                    .font(.bugeye(.footnote, .medium))
                    .foregroundColor(BugeyeTheme.textPrimary)
                    .lineLimit(1)
            }
            Text(record.message ?? "(no message)")
                .font(.bugeye(.caption))
                .foregroundColor(BugeyeTheme.textSecondary)
                .lineLimit(2)
            Text(
                [Self.timeFormatter.string(from: record.timestamp), record.outcome, record.threadName]
                    .compactMap { $0 }.joined(separator: "  ·  ")
            )
            .font(.bugeye(.caption2))
            .foregroundColor(BugeyeTheme.textSecondary)
        }
        .padding(.vertical, 2)
    }
}

struct CrashDetailView: View {
    let record: CrashEntry
    @State private var toast: String?

    private static let formatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return formatter
    }()

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(record.type)
                        .font(.bugeye(.headline))
                        .foregroundColor(BugeyeTheme.textPrimary)
                        .textSelection(.enabled)
                    if let message = record.message {
                        Text(message)
                            .font(.bugeye(.footnote))
                            .foregroundColor(BugeyeTheme.textSecondary)
                            .textSelection(.enabled)
                    }
                }

                if record.kind == .crash {
                    Banner(
                        text: """
                            Reported by MetricKit on a later launch. The time is the end of MetricKit's reporting window, \
                            not the exact moment of the crash. Frames are unsymbolicated (binary + offset); see \
                            Scripts/symbolicate_metrickit.py.
                            """)
                }

                SectionTitle("Summary")
                KeyValueList(pairs: summary)

                if let stack = record.stackTrace, !stack.isEmpty {
                    HStack {
                        SectionTitle("Stack trace")
                        Spacer()
                        Button {
                            UIPasteboard.general.string = stack
                            withAnimation { toast = "Stack trace copied" }
                        } label: {
                            Label("Copy", systemImage: "doc.on.doc")
                                .font(.bugeye(.caption2, .semibold))
                                .foregroundColor(BugeyeTheme.accent)
                        }
                    }
                    Text(stack)
                        .font(.caption2.monospaced())
                        .foregroundColor(BugeyeTheme.textPrimary)
                        .textSelection(.enabled)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(10)
                        .background(BugeyeTheme.surface)
                        .cornerRadius(8)
                }
            }
            .padding(16)
        }
        .bugeyeScreen(title: record.kind.detailTitle)
        .bugeyeToast($toast)
    }

    private var summary: [(key: String, value: String)] {
        var pairs: [(key: String, value: String)] = [
            ("Kind", record.kind.rawValue),
            ("Outcome", record.outcome),
            ("When", Self.formatter.string(from: record.timestamp))
        ]
        if let thread = record.threadName { pairs.append(("Thread", thread)) }
        pairs += record.details.sorted { $0.key < $1.key }.map { ($0.key, $0.value) }
        return pairs
    }
}

extension BugeyeTheme {
    static func outcomeColor(_ kind: CrashEntry.Kind) -> Color {
        switch kind {
        case .uncaught, .crash, .abnormalExit: return error
        case .hang: return burst
        case .handledError, .diagnostic: return warning
        case .breadcrumb: return textSecondary
        }
    }
}
