import SwiftUI

struct TrafficListView: View {
    @ObservedObject private var store = TrafficLog.shared
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var query = ""
    @State private var visibleCount = TrafficListView.pageSize
    @State private var selected: SelectedExchange?
    @State private var confirmingClear = false
    @State private var mockDraft: MockRule?
    @State private var toast: String?

    private static let pageSize = 100

    private var filtered: [HttpExchange] {
        store.transactions.filter { $0.matches(query: query) }
    }

    var body: some View {
        VStack(spacing: 0) {
            SearchField(
                text: $query,
                placeholder: dynamicTypeSize.isAccessibilitySize ? "Search calls" : "Search URL, method, status, auth")
            counterRow
            if filtered.isEmpty {
                emptyState
            } else {
                transactionList
            }
        }
        .onChange(of: query) { _ in visibleCount = Self.pageSize }
        .exchangeDetail($selected)
        .sheet(item: $mockDraft) { draft in
            MockEditorView(rule: draft) { saved in
                MockBook.shared.upsert(saved)
                toast = "Mock rule saved — matching calls are now served by it"
            }
        }
        .bugeyeToast($toast)
        .alert("Clear captured calls?", isPresented: $confirmingClear) {
            Button("Clear", role: .destructive) {
                store.clear()
                visibleCount = Self.pageSize
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Discards all \(counted(store.transactions.count, "call")) in the buffer. Mock rules are kept.")
        }
    }

    private var counterRow: some View {
        Group {
            if dynamicTypeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 6) {
                    counts
                    HStack {
                        exportControl
                        Spacer()
                        clearButton
                    }
                }
            } else {
                HStack {
                    counts
                    Spacer()
                    exportControl
                    clearButton
                }
            }
        }
        .padding(.horizontal, 16)
        .padding(.bottom, 6)
    }

    private var counts: some View {
        Text(
            "\(filtered.count) of \(counted(store.transactions.count, "call"))"
                + (store.transactions.isEmpty || dynamicTypeSize.isAccessibilitySize ? "" : " · swipe left to mock")
        )
        .font(.bugeye(.caption))
        .foregroundColor(BugeyeTheme.textSecondary)
    }

    private var clearButton: some View {
        Button("Clear") { confirmingClear = true }
            .font(.bugeye(.caption, .semibold))
            .lineLimit(1)
            .fixedSize()
            .foregroundColor(store.transactions.isEmpty ? BugeyeTheme.textSecondary : BugeyeTheme.accent)
            .disabled(store.transactions.isEmpty)
    }

    private var narrowed: Bool { filtered.count != store.transactions.count }

    // A choice only exists when a search narrows the list; otherwise export at once.
    @ViewBuilder
    private var exportControl: some View {
        if !store.transactions.isEmpty {
            Group {
                if narrowed {
                    Menu {
                        if !filtered.isEmpty {
                            Button("Export \(counted(filtered.count, "filtered call"))") { exportHAR(filtered) }
                        }
                        Button("Export all \(counted(store.transactions.count, "call"))") {
                            exportHAR(store.transactions)
                        }
                    } label: {
                        exportLabel
                    }
                } else {
                    Button {
                        exportHAR(store.transactions)
                    } label: {
                        exportLabel
                    }
                }
            }
            .padding(.trailing, 10)
            .accessibilityIdentifier("bugeye.network.exportHar")
        }
    }

    private var exportLabel: some View {
        Text("Export HAR")
            .font(.bugeye(.caption, .semibold))
            .lineLimit(1)
            .fixedSize()
            .foregroundColor(BugeyeTheme.accent)
    }

    private func exportHAR(_ calls: [HttpExchange]) {
        let app = SessionManifest.App.current()
        DispatchQueue.global(qos: .userInitiated).async {
            let url = try? ExportFiles.write(named: ExportFiles.name(app: app, at: Date(), extension: "har")) {
                handle in
                try HarExporter(masked: true).write(calls) { try handle.write(contentsOf: $0) }
            }
            DispatchQueue.main.async {
                if let url {
                    OverlayPresenter.shared.share(fileURL: url)
                } else {
                    toast = "Could not write the HAR file"
                }
            }
        }
    }

    private var emptyState: some View {
        EmptyState(
            systemImage: "network",
            title: query.isEmpty ? "No calls captured yet" : "No matches",
            message: query.isEmpty ? "Use the app and they will appear here." : "Nothing matches “\(query)”.")
    }

    private var transactionList: some View {
        List {
            ForEach(filtered.prefix(visibleCount)) { transaction in
                Button {
                    selected = SelectedExchange(id: transaction.id)
                } label: {
                    ExchangeRow(transaction: transaction)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("bugeye.network.call")
                .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                    Button {
                        mockDraft = MockRule.prefilled(from: transaction)
                    } label: {
                        Label("Mock", systemImage: "wand.and.stars")
                    }
                    .tint(BugeyeTheme.accent)
                }
                .contextMenu {
                    Button {
                        mockDraft = MockRule.prefilled(from: transaction)
                    } label: {
                        Label("Mock this call", systemImage: "wand.and.stars")
                    }
                    Button {
                        UIPasteboard.general.string = transaction.maskedURL
                        toast = "URL copied — secrets masked"
                    } label: {
                        Label("Copy URL", systemImage: "link")
                    }
                    Button {
                        UIPasteboard.general.string = transaction.curlCommand
                        toast = "cURL copied — secrets masked"
                    } label: {
                        Label("Copy cURL", systemImage: "doc.on.doc")
                    }
                }
                .listRowBackground(BugeyeTheme.background)
                .listRowSeparatorTint(BugeyeTheme.surfaceRaised)
            }
            if filtered.count > visibleCount {
                Button(action: { visibleCount += Self.pageSize }) {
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
}

struct ExchangeRow: View {
    let transaction: HttpExchange

    private static let timeFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "HH:mm:ss"
        return formatter
    }()

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        Group {
            if dynamicTypeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 6) {
                    HStack(spacing: 10) {
                        MethodBadge(method: transaction.method)
                        status
                    }
                    details
                    timing(alignment: .leading)
                }
            } else {
                HStack(alignment: .top, spacing: 10) {
                    VStack(alignment: .center, spacing: 4) {
                        MethodBadge(method: transaction.method)
                        status
                    }
                    .frame(minWidth: 52)
                    details
                    Spacer(minLength: 4)
                    timing(alignment: .trailing)
                }
            }
        }
        .padding(.vertical, 2)
    }

    private var status: some View {
        Text(transaction.statusText)
            .font(.bugeye(.caption, .bold))
            .foregroundColor(BugeyeTheme.statusColor(for: transaction))
            .lineLimit(1)
            .fixedSize()
    }

    private func timing(alignment: HorizontalAlignment) -> some View {
        VStack(alignment: alignment, spacing: 3) {
            if let duration = transaction.durationMs {
                Text("\(duration) ms")
                    .font(.bugeye(.caption2))
                    .foregroundColor(BugeyeTheme.textSecondary)
            }
            Text(Self.timeFormatter.string(from: transaction.startedAt))
                .font(.bugeye(.caption2))
                .foregroundColor(BugeyeTheme.textSecondary)
        }
    }

    private func tags<Content: View>(@ViewBuilder _ content: () -> Content) -> some View {
        Group {
            if dynamicTypeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 4) { content() }
            } else {
                HStack(spacing: 6) { content() }
            }
        }
    }

    private var details: some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(transaction.path)
                .font(.bugeye(.footnote, .medium))
                .foregroundColor(BugeyeTheme.textPrimary)
                .lineLimit(2)
            tags {
                Text(transaction.host)
                    .font(.bugeye(.caption2))
                    .foregroundColor(BugeyeTheme.textSecondary)
                    .lineLimit(1)
                Text(transaction.authTag)
                    .font(.bugeye(.caption2))
                    .foregroundColor(BugeyeTheme.textSecondary)
                    .padding(.horizontal, 4)
                    .background(BugeyeTheme.surface)
                    .cornerRadius(3)
                if transaction.isMocked {
                    Text(transaction.mockReachedNetwork ? "DELAYED" : "MOCK")
                        .font(.bugeye(.caption2, .bold))
                        .foregroundColor(.white)
                        .padding(.horizontal, 4)
                        .background(BugeyeTheme.mockBadge)
                        .cornerRadius(3)
                }
                if transaction.isRedirectHop {
                    Text("REDIRECT")
                        .font(.bugeye(.caption2, .bold))
                        .foregroundColor(BugeyeTheme.textSecondary)
                }
            }
        }
    }
}
