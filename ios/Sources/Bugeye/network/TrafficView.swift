import SwiftUI

struct TrafficView: View {
    @ObservedObject private var store = TrafficLog.shared
    @StateObject private var feed = LiveFeed(TrafficLog.shared.$transactions, current: TrafficLog.shared.transactions)
    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @FocusState private var searchFocused: Bool
    @Namespace private var searchSpace
    @State private var searching = false
    @State private var query = ""
    @State private var filter = ExchangeFilter.all
    @State private var visibleCount = TrafficView.pageSize
    @State private var selected: SelectedExchange?
    @State private var confirmingClear = false
    @State private var mockDraft: MockRule?
    @State private var toast: String?
    @StateObject private var copier = Copier()
    @State private var showingRepeats = false

    private static let pageSize = 100
    private static let minuteFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "HH:mm"
        return formatter
    }()

    private var filtered: [HttpExchange] {
        feed.rows.filter { filter.includes($0) && $0.matches(query: query) }
    }

    var body: some View {
        VStack(spacing: 0) {
            header
            FilterChips(items: chipItems, selection: $filter).padding(.bottom, Space.s8)
            if filtered.isEmpty {
                emptyState
            } else {
                list
            }
        }
        .bugeyeChrome()
        .onChange(of: query) { _ in visibleCount = Self.pageSize }
        .onChange(of: filter) { _ in visibleCount = Self.pageSize }
        .exchangeDetail($selected)
        .navigationDestination(isPresented: $showingRepeats) {
            RepeatCallsView().bugeyeScreen(title: "Repeats", subtitle: "Calls to the same endpoint")
        }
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

    private var chipItems: [FilterChips<ExchangeFilter>.Item] {
        func count(_ filter: ExchangeFilter) -> Int { feed.rows.filter { filter.includes($0) }.count }
        return [
            .init(value: .all, title: "All"),
            .init(value: .failed, title: "Failed", count: count(.failed)),
            .init(value: .slow, title: "Slow", count: count(.slow)),
            .init(value: .mocked, title: "Mocked", count: count(.mocked))
        ]
    }

    // MARK: Header: the search icon becomes the field

    private var morph: Animation? { reduceMotion ? .easeOut(duration: Motion.fast) : Motion.ease(0.25) }

    private var header: some View {
        HStack(spacing: Space.s4) {
            if searching {
                SearchField(text: $query, placeholder: "Search URL, method, status, auth", focus: $searchFocused)
                    .matchedGeometryEffect(id: "search", in: searchSpace)
                Button("Cancel") { setSearching(false) }
                    .font(.bugeye(.labelSmall)).foregroundColor(BugeyeTheme.accentText)
                    .padding(.horizontal, Space.s8).frame(minHeight: Space.touch)
                    .transition(.opacity)
            } else {
                BarButton(symbol: "chevron.left", label: "Back", identifier: "bugeye.back") { dismiss() }
                    .transition(.opacity)
                VStack(alignment: .leading, spacing: 0) {
                    Text("Network").font(.bugeye(.topBarTitle)).foregroundColor(BugeyeTheme.textPrimary)
                        .accessibilityAddTraits(.isHeader)
                    Text(counted(store.transactions.count, "call")).font(.bugeye(.topBarSubtitle))
                        .foregroundColor(BugeyeTheme.textSecondary).monospacedDigit()
                }
                .transition(.opacity)
                Spacer(minLength: Space.s8)
                Button {
                    setSearching(true)
                } label: {
                    Image(systemName: "magnifyingglass").font(.system(size: 18, weight: .semibold))
                        .foregroundColor(BugeyeTheme.textPrimary).frame(width: Space.touch, height: Space.touch)
                        .background(BugeyeTheme.surface.opacity(0.001), in: Capsule())
                        .matchedGeometryEffect(id: "search", in: searchSpace)
                }
                .accessibilityLabel("Search calls")
                .accessibilityIdentifier("bugeye.network.searchIcon")
                menu
            }
        }
        .padding(.leading, searching ? Space.gutter : Space.s6).padding(.trailing, Space.s10)
        .padding(.top, Space.s4).padding(.bottom, Space.s6).frame(minHeight: 62)
        .animation(morph, value: searching)
    }

    private func setSearching(_ on: Bool) {
        if on {
            searching = true
            DispatchQueue.main.async { searchFocused = true }
        } else {
            searchFocused = false
            query = ""
            searching = false
        }
    }

    private var narrowed: Bool { filtered.count != store.transactions.count }

    private var menu: some View {
        Menu {
            if !store.transactions.isEmpty {
                if narrowed && !filtered.isEmpty {
                    Button {
                        exportHAR(filtered)
                    } label: {
                        Label("Export \(counted(filtered.count, "filtered call"))", systemImage: "square.and.arrow.up")
                    }
                }
                Button {
                    exportHAR(store.transactions)
                } label: {
                    Label(
                        narrowed ? "Export all \(counted(store.transactions.count, "call"))" : "Export HAR",
                        systemImage: "square.and.arrow.up")
                }
                .accessibilityIdentifier("bugeye.network.exportHar")
            }
            Button {
                showingRepeats = true
            } label: {
                Label("Repeats", systemImage: "repeat")
            }
            .accessibilityIdentifier("bugeye.network.repeats")
            Button(role: .destructive) {
                confirmingClear = true
            } label: {
                Label("Clear", systemImage: "trash")
            }
            .disabled(store.transactions.isEmpty)
        } label: {
            Image(systemName: "ellipsis").font(.system(size: 18, weight: .semibold))
                .foregroundColor(BugeyeTheme.textPrimary).frame(width: Space.touch, height: Space.touch)
                .contentShape(Rectangle())
        }
        .accessibilityLabel("More")
        .accessibilityIdentifier("bugeye.network.more")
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

    // MARK: Content

    private var emptyState: some View {
        let searched = !query.isEmpty || filter != .all
        return EmptyState(
            systemImage: "globe", title: searched ? "No matches" : "No calls captured yet",
            message: searched
                ? (query.isEmpty ? "No calls in this filter." : "Nothing matches “\(query)”.")
                : "Use the app and they will appear here.")
    }

    private var list: some View {
        LiveScroll(rows: filtered, batch: feed.batch) { visible in
            let shown = Array(visible.prefix(visibleCount))
            LazyVStack(alignment: .leading, spacing: Space.s16) {
                repeatsCallout
                ForEach(MinuteGroup.group(shown)) { group in
                    VStack(alignment: .leading, spacing: Space.s8) {
                        SectionLabel(Self.minuteFormatter.string(from: group.start)).padding(.leading, Space.s4)
                        ListCard {
                            DividedRows(data: group.calls, inset: 64) { call in row(call) }
                        }
                    }
                }
                if visible.count > visibleCount {
                    BugeyeButton(
                        title: "Show \(min(Self.pageSize, visible.count - visibleCount)) more of \(visible.count)",
                        kind: .outline, small: true
                    ) { visibleCount += Self.pageSize }
                    .frame(maxWidth: .infinity)
                }
            }
            .padding(.horizontal, Space.gutter).padding(.bottom, Space.s24)
        }
    }

    @ViewBuilder
    private var repeatsCallout: some View {
        let groups = RepeatCallDetector.groups(in: store.transactions)
        if !groups.isEmpty && query.isEmpty && filter == .all {
            Callout(
                symbol: "repeat", tone: .amber,
                title: "\(counted(groups.count, "endpoint")) called more than once",
                linkTitle: "Review"
            ) { showingRepeats = true }
        }
    }

    private func row(_ call: HttpExchange) -> some View {
        Button {
            selected = SelectedExchange(id: call.id)
        } label: {
            ExchangeRow(call: call).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .transition(.opacity)
        .accessibilityIdentifier("bugeye.network.call")
        .contextMenu {
            Button {
                mockDraft = MockRule.prefilled(from: call)
            } label: {
                Label("Mock this call", systemImage: "checklist")
            }
            Button {
                copier.copy(call.maskedURL, as: "url")
            } label: {
                Label("Copy URL", systemImage: "link")
            }
            Button {
                copier.copy(call.curlCommand, as: "curl")
            } label: {
                Label("Copy cURL", systemImage: "doc.on.doc")
            }
        }
    }
}

/// The status code as a tile, the path, then "METHOD · duration".
struct ExchangeRow: View {
    let call: HttpExchange
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        HStack(spacing: Space.s12) {
            StatusTile(text: call.statusText, kind: kind, inFlight: call.state == .inFlight)
            VStack(alignment: .leading, spacing: Space.s2) {
                Text(call.path).font(.bugeye(.bodyStrong)).foregroundColor(BugeyeTheme.textPrimary).lineLimit(2)
                Text(detail).font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary).monospacedDigit()
                    .contentTransition(reduceMotion ? .opacity : .numericText()).lineLimit(1)
                    .animation(Motion.respecting(reduceMotion, Motion.spatial), value: detail)
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, Space.s12).padding(.vertical, Space.s10).frame(minHeight: 58)
        .accessibilityElement(children: .combine)
    }

    private var kind: StatusTile.Kind {
        if call.isFailure { return .failure }
        if call.isMocked { return .mocked }
        return .neutral
    }

    private var detail: String {
        var parts = [call.method]
        if let duration = call.durationMs {
            parts.append(formatDuration(ms: duration))
        } else if call.state == .inFlight {
            parts.append("In flight")
        }
        if call.isRedirectHop { parts.append("redirect") }
        if call.isMocked { parts.append(call.mockReachedNetwork ? "delayed" : "mocked") }
        return parts.joined(separator: " · ")
    }
}

// A cover, not a NavigationLink, because live traffic rebuilds rows and pops a pushed detail.
struct SelectedExchange: Identifiable {
    let id: UUID
}

extension View {
    func exchangeDetail(_ selection: Binding<SelectedExchange?>) -> some View {
        fullScreenCover(item: selection) { selected in
            CoverNavigation(
                onBack: { selection.wrappedValue = nil },
                content: {
                    ExchangeDetailView(transactionId: selected.id)
                })
        }
    }
}
