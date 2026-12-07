import SwiftUI

/// Activity: analytics events and crashes behind two pills.
struct LogsHubView: View {
    private enum Tab: Hashable { case events, crashes }

    @State private var tab = Tab.events

    var body: some View {
        VStack(spacing: Space.s12) {
            HStack {
                Pills(
                    items: [.init(value: .events, title: "Events"), .init(value: .crashes, title: "Crashes")],
                    selection: $tab, fill: false)
                Spacer(minLength: 0)
            }
            .padding(.horizontal, Space.gutter)

            switch tab {
            case .events: EventsView()
            case .crashes: CrashListView()
            }
        }
        .bugeyeScreen(title: "Activity")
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
            SearchField(text: $query, placeholder: "Search type, message, outcome").padding(.horizontal, Space.gutter)
            HStack(spacing: Space.s8) {
                Text("\(filtered.count) of \(counted(store.records.count, "entry", many: "entries"))")
                    .font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary).monospacedDigit()
                Button {
                    showingScope.toggle()
                } label: {
                    Image(systemName: "info.circle").font(.system(size: 16)).foregroundColor(BugeyeTheme.accentText)
                        .frame(width: 32, height: 32)
                }
                .accessibilityLabel("What is captured")
                Spacer()
                BugeyeButton(title: "Clear", symbol: "trash", kind: .ghost, small: true) { confirmingClear = true }
                    .disabled(store.records.isEmpty)
            }
            .padding(.horizontal, Space.gutter).padding(.vertical, Space.s8)

            ScrollView {
                VStack(alignment: .leading, spacing: Space.s16) {
                    ReadOnlyNotice(reason: store.readOnlyReason)
                    if showingScope || store.records.isEmpty {
                        Callout(
                            symbol: "info.circle", tone: .violet, title: "What is captured", message: Self.scopeNote)
                    }
                    if filtered.isEmpty {
                        EmptyState(
                            systemImage: "checkmark.shield",
                            title: query.isEmpty ? "No crashes recorded" : "No matches",
                            message: query.isEmpty
                                ? "Crashes, hangs and failed calls land here and survive restarts."
                                : "Nothing matches “\(query)”."
                        )
                        .frame(minHeight: 260)
                    } else {
                        ListCard {
                            DividedRows(data: filtered, inset: 60) { record in
                                Button {
                                    selected = record
                                } label: {
                                    CrashRow(record: record).contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                }
                .padding(.horizontal, Space.gutter).padding(.bottom, Space.s24)
            }
            .dismissesKeyboardOnScroll()
        }
        .alert("Clear crashes?", isPresented: $confirmingClear) {
            Button("Clear", role: .destructive) { store.clear() }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text(
                "Discards all \(counted(store.records.count, "entry", many: "entries")) and deletes the file they are persisted in. This is the one log that survives restarts."
            )
        }
        .pushedDetail(item: $selected) { CrashDetailView(record: $0) }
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
        HStack(spacing: Space.s12) {
            IconTile(symbol: record.kind.symbol, tone: record.kind.tone, radius: Radius.tile)
            VStack(alignment: .leading, spacing: Space.s2) {
                Text(record.type).font(.bugeye(.bodyStrong)).foregroundColor(BugeyeTheme.textPrimary).lineLimit(1)
                Text("\(record.kind.rawValue.capitalized) · \(Self.timeFormatter.string(from: record.timestamp))")
                    .font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary).monospacedDigit()
                    .lineLimit(1)
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, Space.s12).padding(.vertical, Space.s10).frame(minHeight: 58)
        .accessibilityElement(children: .combine)
    }
}

extension CrashEntry.Kind {
    var tone: BugeyeTheme.Tone {
        switch self {
        case .uncaught, .crash, .abnormalExit: return .danger
        case .hang, .handledError, .diagnostic: return .amber
        case .breadcrumb: return .neutral
        }
    }

    var symbol: String {
        switch self {
        case .uncaught, .crash, .abnormalExit: return "exclamationmark.triangle"
        case .hang: return "hourglass"
        case .handledError, .diagnostic: return "exclamationmark.circle"
        case .breadcrumb: return "arrow.turn.down.right"
        }
    }
}

struct CrashDetailView: View {
    let record: CrashEntry
    @StateObject private var copier = Copier()

    private static let formatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return formatter
    }()

    var body: some View {
        ScreenScroll {
            if let message = record.message {
                Text(message).font(.bugeye(.body)).foregroundColor(BugeyeTheme.textSecondary).textSelection(.enabled)
            }

            if record.kind == .crash {
                Callout(
                    symbol: "info.circle", tone: .amber, title: "Reported by MetricKit",
                    message: """
                        It arrived on a later launch. The time is the end of MetricKit's reporting window, not the \
                        exact moment of the crash. Frames are unsymbolicated (binary + offset); see \
                        Scripts/symbolicate_metrickit.py.
                        """)
            }

            SectionHeader(title: "Summary")
            KeyValueList(pairs: summary)

            if let stack = record.stackTrace.map(StackSymbols.demangled), !stack.isEmpty {
                CodeBlock(title: "Stack trace", text: AttributedString(stack), copied: copier.isCopied("stack")) {
                    copier.copy(stack, as: "stack")
                }
            }
        }
        .bugeyeScreen(title: record.type, subtitle: record.kind.detailTitle)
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

/// Stacks are stored as captured; only what is shown and copied gets readable symbols.
enum StackSymbols {
    private static let mangled = try? NSRegularExpression(pattern: #"(?<![\w$])(?:_?\$[sS]|_Z)[\w$]+"#)

    static func demangled(_ stack: String) -> String {
        guard let mangled else { return stack }
        let text = stack as NSString
        var result = ""
        var cursor = 0
        for match in mangled.matches(in: stack, range: NSRange(location: 0, length: text.length)) {
            result += text.substring(with: NSRange(location: cursor, length: match.range.location - cursor))
            result += MachStats.demangle(text.substring(with: match.range))
            cursor = match.range.location + match.range.length
        }
        return result + text.substring(from: cursor)
    }
}

extension BugeyeTheme {
    static func outcomeColor(_ kind: CrashEntry.Kind) -> Color { kind.tone.ink }
}
