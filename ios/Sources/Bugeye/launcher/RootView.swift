import SwiftUI

struct RootView: View {
    /// A failure to open straight away, picked from the bubble's peek.
    var opening: BugeyeFailure.Source?
    let onClose: () -> Void
    @State private var sharingSession = false
    @State private var showingTarget: Bool
    @StateObject private var rankings = ToolRankingStore.openingPanel()
    @ObservedObject private var tools = ToolRegistry.shared
    @Environment(\.dynamicTypeSize) private var typeSize

    init(opening: BugeyeFailure.Source? = nil, onClose: @escaping () -> Void) {
        self.opening = opening
        self.onClose = onClose
        _showingTarget = State(initialValue: opening != nil)
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: Space.s24) {
                    AppHeader(
                        name: appName, version: appVersion, bundleId: app.id, icon: appIcon,
                        facts: [
                            ("Build", buildType), ("Device", DeviceNames.name(for: device.model)),
                            ("System", "iOS \(device.osVersion)")
                        ]
                    )
                    .padding(.top, Space.s8)
                    VStack(spacing: Space.s12) {
                        ForEach(rows(of: rankings.ranking.top, size: stacked ? 1 : 2), id: \.first) { row in
                            HStack(spacing: Space.s12) {
                                ForEach(row, id: \.self) { tool in tile(tool) }
                                if row.count == 1 && !stacked { Color.clear.frame(maxWidth: .infinity) }
                            }
                            .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                    if !tools.sections.isEmpty { YourToolsGroup(sections: tools.sections) }
                    VStack(alignment: .leading, spacing: Space.s12) {
                        SectionLabel("More tools")
                        if stacked { moreToolsList } else { moreToolsGrid }
                    }
                }
                .padding(.horizontal, Space.gutter).padding(.bottom, Space.s32)
            }
            .safeAreaInset(edge: .top, spacing: 0) { topRow }
            .safeAreaInset(edge: .bottom, spacing: 0) { shareBar }
            .background(BugeyeTheme.canvas.ignoresSafeArea())
            .bugeyeChrome()
            .sheet(isPresented: $sharingSession) {
                ShareSessionView { sharingSession = false }
            }
            .navigationDestination(isPresented: $showingTarget) { target }
        }
        .tint(BugeyeTheme.accentText)
    }

    @ViewBuilder
    private var target: some View {
        switch opening {
        case .call(let id)?: ExchangeDetailView(transactionId: id)
        case .crash(let id)?:
            if let record = CrashLog.shared.records.first(where: { $0.id == id }) { CrashDetailView(record: record) }
        case nil: EmptyView()
        }
    }

    private var topRow: some View {
        HStack(spacing: Space.s12) {
            IconButton(symbol: "xmark", label: "Close Bugeye", action: onClose)
            Spacer()
            AppearanceButton()
        }
        .padding(.horizontal, Space.gutter).padding(.vertical, Space.s8)
        .background(BugeyeTheme.canvas)
    }

    /// Home's one primary action; the tiles scroll under a short fade into it.
    private var shareBar: some View {
        BugeyeButton(
            title: "Share session", symbol: "square.and.arrow.up", tall: true, identifier: "bugeye.shareSession"
        ) { sharingSession = true }
        .padding(.horizontal, Space.gutter).padding(.vertical, Space.s8)
        .background(alignment: .top) {
            VStack(spacing: 0) {
                LinearGradient(
                    colors: [BugeyeTheme.canvas.opacity(0), BugeyeTheme.canvas], startPoint: .top, endPoint: .bottom
                )
                .frame(height: Space.s24)
                BugeyeTheme.canvas
            }
            .padding(.top, -Space.s24)
            .ignoresSafeArea(edges: .bottom)
            .allowsHitTesting(false)
        }
    }

    // MARK: Identity

    /// Set by snapshot tests, whose host app is Xcode's test runner; the pinned icon goes with it.
    static var pinnedApp: SessionManifest.App?
    static var pinnedIcon: UIImage?
    static var pinnedDevice: SessionManifest.Device?

    private var app: SessionManifest.App { Self.pinnedApp ?? SessionManifest.App.current() }
    private var appIcon: UIImage? { Self.pinnedApp == nil ? AppHeader.primaryIcon() : Self.pinnedIcon }
    private var device: SessionManifest.Device { Self.pinnedDevice ?? SessionManifest.Device.current() }
    private var appName: String { app.name ?? "Bugeye" }

    private var appVersion: String {
        switch (app.version, app.build) {
        case (let version?, let build?): return "\(version) (\(build))"
        case (let version?, nil): return version
        case (nil, let build?): return "build \(build)"
        default: return "—"
        }
    }

    private var buildType: String {
        #if DEBUG
            return "Debug"
        #else
            return BuildEnvironment.current.isTestFlight ? "TestFlight" : "Release"
        #endif
    }

    // MARK: Tiles

    private func rows(of tools: [HubTool], size: Int) -> [[HubTool]] {
        stride(from: 0, to: tools.count, by: size).map { Array(tools[$0..<min($0 + size, tools.count)]) }
    }

    private func tile(_ tool: HubTool) -> some View {
        link(tool) {
            switch tool {
            case .network: NetworkTile()
            case .mocks: MocksTile()
            case .activity: ActivityTile()
            case .preferences: PlainTile(tool: tool, subtitle: "View and edit")
            case .links: PlainTile(tool: tool, subtitle: counted(LinkBook.links.count, "link"))
            case .flags: FlagsTile()
            case .performance: PerformanceTile()
            case .webviews: WebViewsTile()
            case .launch: PlainTile(tool: tool, subtitle: "Cold and hot start")
            case .connectivity: PlainTile(tool: tool, subtitle: "TLS probes")
            case .liveEvents: LiveEventsTile()
            }
        }
    }

    private func square(_ tool: HubTool) -> some View {
        link(tool) { ToolSquare(symbol: tool.symbol, title: tool.title) }
    }

    /// At accessibility text sizes the tiles take a row each and the other tools become a list, so no name breaks.
    private var stacked: Bool { typeSize.isAccessibilitySize }

    private var moreToolsGrid: some View {
        VStack(spacing: Space.s12) {
            ForEach(rows(of: rankings.ranking.others, size: 3), id: \.first) { row in
                HStack(spacing: Space.s12) {
                    ForEach(row, id: \.self) { tool in square(tool) }
                    ForEach(0..<(3 - row.count), id: \.self) { _ in
                        Color.clear.frame(maxWidth: .infinity)
                    }
                }
                .fixedSize(horizontal: false, vertical: true)
            }
        }
    }

    private var moreToolsList: some View {
        ListCard {
            ForEach(Array(rankings.ranking.others.enumerated()), id: \.element) { index, tool in
                if index > 0 { HairlineDivider(inset: Space.s16) }
                link(tool) { ToolListRow(symbol: tool.symbol, title: tool.title) }
            }
        }
    }

    private func link<Label: View>(_ tool: HubTool, @ViewBuilder label: () -> Label) -> some View {
        NavigationLink(destination: destination(tool)) { label() }
            .buttonStyle(PressableStyle())
            .simultaneousGesture(TapGesture().onEnded { rankings.recordOpen(tool) })
            .accessibilityIdentifier("bugeye.card.\(tool.accessibilityId)")
    }

    @ViewBuilder
    private func destination(_ tool: HubTool) -> some View {
        switch tool {
        case .network: TrafficView()
        case .mocks: MockListView()
        case .activity: LogsHubView()
        case .preferences: PreferencesView()
        case .liveEvents: LiveEventsView()
        case .performance: PerfView()
        case .webviews: WebTrailView()
        case .links: LinkLauncherView()
        case .launch: LaunchStatsView()
        case .flags: FlagsView()
        case .connectivity: ConnectivityView()
        }
    }
}

extension HubTool {
    var title: String {
        switch self {
        case .network: return "Network"
        case .mocks: return "Mock rules"
        case .activity: return "Activity"
        case .preferences: return "Preferences"
        case .liveEvents: return "Live events"
        case .performance: return "Performance"
        case .webviews: return "WebView history"
        case .links: return "Links"
        case .launch: return "Launch stats"
        case .flags: return "Flags"
        case .connectivity: return "Connectivity"
        }
    }

    var symbol: String {
        switch self {
        case .network: return "globe"
        case .mocks: return "checklist"
        case .activity: return "chart.bar.xaxis"
        case .preferences: return "server.rack"
        case .liveEvents: return "dot.radiowaves.left.and.right"
        case .performance: return "memorychip"
        case .webviews: return "macwindow"
        case .links: return "link"
        case .launch: return "gauge.with.needle"
        case .flags: return "flag"
        case .connectivity: return "antenna.radiowaves.left.and.right"
        }
    }

    var tone: BugeyeTheme.Tone {
        switch self {
        case .network, .links, .flags: return .accent
        case .mocks, .liveEvents, .preferences: return .violet
        case .activity, .webviews: return .blue
        case .performance, .launch: return .amber
        case .connectivity: return .green
        }
    }

    /// Kept from the earlier card identifiers, which UI tests use.
    var accessibilityId: String {
        switch self {
        case .activity: return "logs"
        default: return rawValue
        }
    }
}

private struct PlainTile: View {
    let tool: HubTool
    let subtitle: String

    var body: some View {
        ToolTile(symbol: tool.symbol, title: tool.title, subtitle: subtitle, tone: tool.tone) { EmptyView() }
    }
}

private struct NetworkTile: View {
    @ObservedObject private var store = TrafficLog.shared

    var body: some View {
        let failed = store.transactions.filter { $0.statusTone == .error || $0.state == .failed }.count
        ToolTile(
            symbol: HubTool.network.symbol, title: "Network",
            subtitle: counted(store.transactions.count, "call"), tone: HubTool.network.tone
        ) {
            if failed > 0 { CountBadge(text: "\(failed) failed", tone: .danger) }
        }
    }
}

private struct MocksTile: View {
    @ObservedObject private var store = MockBook.shared

    var body: some View {
        let active = store.rules.filter(\.enabled).count
        ToolTile(
            symbol: HubTool.mocks.symbol, title: "Mock rules",
            subtitle: "\(active) of \(counted(store.rules.count, "rule"))", tone: HubTool.mocks.tone
        ) {
            if active > 0 { CountBadge(text: "\(active) on") }
        }
    }
}

private struct ActivityTile: View {
    @ObservedObject private var events = EventLog.shared
    @ObservedObject private var crashes = CrashLog.shared

    var body: some View {
        ToolTile(
            symbol: HubTool.activity.symbol, title: "Activity",
            subtitle: counted(events.records.count, "event"), tone: HubTool.activity.tone
        ) {
            if let badge = crashBadge(crashes.records) { CountBadge(text: badge, tone: .danger) }
        }
    }
}

/// Counts failures only, so breadcrumbs and suppressed errors never read as crashes.
func crashBadge(_ records: [CrashEntry]) -> String? {
    let count = records.filter { Failures.isFailure($0) }.count
    return count > 0 ? counted(count, "crash", many: "crashes") : nil
}

private struct FlagsTile: View {
    @ObservedObject private var board = FlagBoard.shared

    var body: some View {
        PlainTile(tool: .flags, subtitle: counted(board.flags.count, "flag"))
    }
}

private struct PerformanceTile: View {
    @ObservedObject private var store = CrashLog.shared
    @ObservedObject private var attention = PerfAttention.shared

    var body: some View {
        let unseen = PerfAttention.unseen(store.records, since: attention.seenAt)
        ToolTile(
            symbol: HubTool.performance.symbol, title: "Performance", subtitle: "CPU, memory, fps",
            tone: HubTool.performance.tone
        ) {
            if unseen > 0 { CountBadge(text: "\(unseen) new", tone: .danger) }
        }
    }
}

private struct WebViewsTile: View {
    @ObservedObject private var store = WebTrail.shared

    var body: some View {
        PlainTile(tool: .webviews, subtitle: counted(store.sessions.count, "screen"))
    }
}

private struct LiveEventsTile: View {
    @ObservedObject private var store = SdkEventLog.shared

    var body: some View {
        PlainTile(tool: .liveEvents, subtitle: counted(store.totalCount, "event"))
    }
}
