import SwiftUI

struct RootView: View {
    let onClose: () -> Void
    @State private var sharingSession = false

    var body: some View {
        NavigationView {
            ScrollView {
                VStack(alignment: .leading, spacing: 10) {
                    Text("Debug tools · \(BugeyeHub.config.badgeText)")
                        .font(.bugeye(.footnote))
                        .foregroundColor(BugeyeTheme.textSecondary)
                        .padding(.bottom, 4)

                    card(
                        Card(
                            id: "network", title: "Network", icon: "network",
                            subtitle: "Inspect API calls, find duplicates, mock and tweak responses"),
                        destination: TrafficView()
                    ) {
                        TrafficBadge()
                    }
                    card(
                        Card(
                            id: "mocks", title: "Mock rules", icon: "wand.and.stars",
                            subtitle: "Serve canned responses, errors and latency without a backend"),
                        destination: MockListView().bugeyeScreen(title: "Mock rules")
                    ) {
                        MockBadge()
                    }
                    card(
                        Card(
                            id: "logs", title: "Logs", icon: "list.bullet.rectangle",
                            subtitle: "Reported events, crashes and exceptions"),
                        destination: LogsHubView()
                    ) {
                        EventsBadge()
                    }
                    card(
                        Card(
                            id: "liveEvents", title: "Live events", icon: "dot.radiowaves.left.and.right",
                            subtitle: "Every SDK event the moment it is queued, with the final properties sent"),
                        destination: LiveEventsView()
                    ) {
                        LiveEventsBadge()
                    }
                    card(
                        Card(
                            id: "performance", title: "Performance", icon: "gauge",
                            subtitle:
                                "Live CPU, memory and fps; what is using the CPU; freezes with their stack; crashes and silent kills"
                        ),
                        destination: PerfView()
                    ) {
                        FreezeBadge()
                    }
                    card(
                        Card(
                            id: "webviews", title: "WebView history", icon: "safari",
                            subtitle: "Every web screen the app opened: URL, local storage and navigations"),
                        destination: WebTrailView()
                    ) {
                        WebTrailBadge()
                    }
                    card(
                        Card(
                            id: "links", title: "Links", icon: "link",
                            subtitle: "Open any link the host app registered"),
                        destination: LinkLauncherView()
                    ) {
                        EmptyView()
                    }
                    card(
                        Card(
                            id: "launch", title: "Launch stats", icon: "speedometer",
                            subtitle: "Cold start, hot start and time to fully drawn"),
                        destination: LaunchStatsView()
                    ) {
                        EmptyView()
                    }
                    card(
                        Card(
                            id: "flags", title: "Flags", icon: "flag",
                            subtitle: "Switch registered flags on for this device"),
                        destination: FlagsView()
                    ) {
                        EmptyView()
                    }

                    card(
                        Card(
                            id: "connectivity", title: "Connectivity", icon: "antenna.radiowaves.left.and.right",
                            subtitle: "Run TLS handshake probes against hosts from this device, on this network"),
                        destination: ConnectivityView().bugeyeScreen(title: "Connectivity")
                    ) {
                        EmptyView()
                    }
                }
                .padding(16)
            }
            .background(BugeyeTheme.background.ignoresSafeArea())
            .navigationTitle("Bugeye")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarLeading) {
                    Button(action: onClose) {
                        Image(systemName: "xmark.circle.fill")
                            .foregroundColor(BugeyeTheme.textSecondary)
                    }
                    .accessibilityLabel("Close Bugeye")
                }
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button {
                        sharingSession = true
                    } label: {
                        Image(systemName: "square.and.arrow.up")
                            .foregroundColor(BugeyeTheme.accent)
                    }
                    .accessibilityLabel("Share session")
                    .accessibilityIdentifier("bugeye.shareSession")
                }
            }
            .sheet(isPresented: $sharingSession) {
                ShareSessionView { sharingSession = false }
            }
        }
        .navigationViewStyle(.stack)
        .preferredColorScheme(.dark)
        .accentColor(BugeyeTheme.accent)
    }

    private struct Card {
        let id: String
        let title: String
        let icon: String
        let subtitle: String
    }

    private func card<Destination: View, Badge: View>(
        _ card: Card,
        destination: Destination,
        @ViewBuilder badge: () -> Badge
    ) -> some View {
        NavigationLink(destination: destination) {
            HStack(spacing: 14) {
                Image(systemName: card.icon)
                    .font(.bugeye(.title3))
                    .foregroundColor(BugeyeTheme.accent)
                    .frame(width: 28)
                VStack(alignment: .leading, spacing: 3) {
                    Text(card.title)
                        .font(.bugeye(.subheadline, .semibold))
                        .foregroundColor(BugeyeTheme.textPrimary)
                    Text(card.subtitle)
                        .font(.bugeye(.caption))
                        .foregroundColor(BugeyeTheme.textSecondary)
                        .multilineTextAlignment(.leading)
                }
                Spacer(minLength: 8)
                badge()
                Image(systemName: "chevron.right")
                    .font(.bugeye(.caption, .semibold))
                    .foregroundColor(BugeyeTheme.textSecondary)
            }
            .padding(16)
            .background(BugeyeTheme.surface)
            .cornerRadius(12)
        }
        .accessibilityIdentifier("bugeye.card.\(card.id)")
    }
}

private struct TrafficBadge: View {
    @ObservedObject private var store = TrafficLog.shared

    var body: some View {
        CountBadge(text: "\(store.transactions.count)")
    }
}

private struct MockBadge: View {
    @ObservedObject private var store = MockBook.shared

    var body: some View {
        let active = store.rules.filter(\.enabled).count
        if active > 0 {
            CountBadge(text: "\(active) on", color: BugeyeTheme.mockBadge)
        }
    }
}

private struct EventsBadge: View {
    @ObservedObject private var store = EventLog.shared

    var body: some View {
        CountBadge(text: "\(store.records.count)")
    }
}

private struct LiveEventsBadge: View {
    @ObservedObject private var store = SdkEventLog.shared

    var body: some View {
        CountBadge(text: "\(store.totalCount)")
    }
}

private struct FreezeBadge: View {
    @ObservedObject private var store = CrashLog.shared
    @ObservedObject private var attention = PerfAttention.shared

    var body: some View {
        let unseen = PerfAttention.unseen(store.records, since: attention.seenAt)
        if unseen > 0 {
            CountBadge(text: "\(unseen) new since you last looked", color: BugeyeTheme.burst.opacity(0.8))
        }
    }
}

private struct WebTrailBadge: View {
    @ObservedObject private var store = WebTrail.shared

    var body: some View {
        if !store.sessions.isEmpty {
            CountBadge(text: "\(store.sessions.count)")
        }
    }
}

struct CountBadge: View {
    let text: String
    var color: Color = BugeyeTheme.surfaceRaised

    var body: some View {
        Text(text)
            .font(.bugeye(.caption2, .bold).monospacedDigit())
            .foregroundColor(BugeyeTheme.textPrimary)
            .padding(.horizontal, 7)
            .padding(.vertical, 3)
            .background(color)
            .cornerRadius(8)
    }
}
