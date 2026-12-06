import SwiftUI

struct TrafficListView: View {
    @ObservedObject private var store = TrafficLog.shared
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
            SearchField(text: $query, placeholder: "Search URL, method, status, auth")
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
            Text("Discards all \(store.transactions.count) calls in the buffer. Mock rules are kept.")
        }
    }

    private var counterRow: some View {
        HStack {
            Text("\(filtered.count) of \(store.transactions.count) calls")
                .font(.caption)
                .foregroundColor(BugeyeTheme.textSecondary)
            if !store.transactions.isEmpty {
                Text("· swipe left to mock")
                    .font(.caption)
                    .foregroundColor(BugeyeTheme.textSecondary.opacity(0.7))
            }
            Spacer()
            exportControl
            Button("Clear") { confirmingClear = true }
                .font(.caption.weight(.semibold))
                .foregroundColor(store.transactions.isEmpty ? BugeyeTheme.textSecondary : BugeyeTheme.accent)
                .disabled(store.transactions.isEmpty)
        }
        .padding(.horizontal, 16)
        .padding(.bottom, 6)
    }

    private var narrowed: Bool { filtered.count != store.transactions.count }

    // A choice only exists when a search narrows the list; otherwise export at once.
    @ViewBuilder
    private var exportControl: some View {
        if !store.transactions.isEmpty {
            Group {
                if narrowed {
                    Menu {
                        Button("Export \(filtered.count) filtered calls") { exportHAR(filtered) }
                        Button("Export all \(store.transactions.count) calls") { exportHAR(store.transactions) }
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
            .font(.caption.weight(.semibold))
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
                        .font(.footnote.weight(.semibold))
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

    var body: some View {
        HStack(alignment: .top, spacing: 10) {
            VStack(alignment: .center, spacing: 4) {
                MethodBadge(method: transaction.method)
                Text(transaction.statusText)
                    .font(.caption.weight(.bold))
                    .foregroundColor(BugeyeTheme.statusColor(for: transaction))
            }
            .frame(width: 52)

            VStack(alignment: .leading, spacing: 3) {
                Text(transaction.path)
                    .font(.footnote.weight(.medium))
                    .foregroundColor(BugeyeTheme.textPrimary)
                    .lineLimit(2)
                HStack(spacing: 6) {
                    Text(transaction.host)
                        .font(.caption2)
                        .foregroundColor(BugeyeTheme.textSecondary)
                        .lineLimit(1)
                    Text(transaction.authTag)
                        .font(.caption2)
                        .foregroundColor(BugeyeTheme.textSecondary)
                        .padding(.horizontal, 4)
                        .background(BugeyeTheme.surface)
                        .cornerRadius(3)
                    if transaction.isMocked {
                        Text(transaction.mockReachedNetwork ? "DELAYED" : "MOCK")
                            .font(.caption2.weight(.bold))
                            .foregroundColor(.white)
                            .padding(.horizontal, 4)
                            .background(BugeyeTheme.mockBadge)
                            .cornerRadius(3)
                    }
                    if transaction.isRedirectHop {
                        Text("REDIRECT")
                            .font(.caption2.weight(.bold))
                            .foregroundColor(BugeyeTheme.textSecondary)
                    }
                }
            }

            Spacer(minLength: 4)

            VStack(alignment: .trailing, spacing: 3) {
                if let duration = transaction.durationMs {
                    Text("\(duration) ms")
                        .font(.caption2)
                        .foregroundColor(BugeyeTheme.textSecondary)
                }
                Text(Self.timeFormatter.string(from: transaction.startedAt))
                    .font(.caption2)
                    .foregroundColor(BugeyeTheme.textSecondary)
            }
        }
        .padding(.vertical, 2)
    }
}
