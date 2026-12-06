import SwiftUI

struct ConnectivityView: View {
    @StateObject private var runner = ConnectivityRunner()
    @State private var selection = ConnectivityView.customTag
    @State private var customTarget = ""
    @State private var attemptsPerProbe = 10
    @StateObject private var copier = Copier()
    @State private var openGroups = Set<String>()
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private static let customTag = "__custom__"
    private let hosts = BugeyeHub.config.probeHosts

    private var targetHost: String? {
        selection == Self.customTag ? ConnectivityRunner.host(from: customTarget) : selection
    }

    init() {
        _selection = State(initialValue: BugeyeHub.config.probeHosts.first ?? ConnectivityView.customTag)
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Space.s16) {
                targetSection
                controls
                if stale { staleNote }
                statusRow
                if !runner.environment.isEmpty { environmentCard }
                if runner.attempts.isEmpty && !runner.isRunning {
                    Text("Run a test to see how this device reaches the host.")
                        .font(.bugeye(.body))
                        .foregroundColor(BugeyeTheme.textSecondary)
                }
                if !runner.attempts.isEmpty {
                    summaryCard
                    attemptsList
                }
            }
            .padding(.horizontal, Space.gutter).padding(.bottom, Space.s24)
        }
        .bugeyeScreen(title: "Connectivity", subtitle: "TLS probes") {
            reportRow
        }
    }

    private var targetSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            if !hosts.isEmpty {
                Menu {
                    SwiftUI.Picker("Target", selection: $selection) {
                        ForEach(hosts, id: \.self) { Text($0).tag($0) }
                        Text("Custom").tag(Self.customTag)
                    }
                } label: {
                    Label(selection == Self.customTag ? "Custom" : "Host list", systemImage: "list.bullet")
                        .font(.bugeye(.labelSmall))
                        .foregroundColor(BugeyeTheme.accentText)
                }
                .disabled(runner.isRunning)
            }
            if selection == Self.customTag {
                TextField("", text: $customTarget)
                    .placeholder(shown: customTarget.isEmpty, text: "Paste a URL or a host")
                    .foregroundColor(BugeyeTheme.textPrimary)
                    .tint(BugeyeTheme.accentText)
                    .autocapitalization(.none)
                    .disableAutocorrection(true)
                    .keyboardType(.URL)
                    .font(.bugeye(.mono))
                    .padding(.horizontal, Space.s16).frame(minHeight: 44)
                    .background(BugeyeTheme.surface, in: Capsule())
                    .overlay(Capsule().stroke(BugeyeTheme.border, lineWidth: 1))
            }
            Text(targetHost ?? "No valid host")
                .font(.bugeye(.mono))
                .foregroundColor(targetHost == nil ? BugeyeTheme.dangerText : BugeyeTheme.textSecondary)
                .lineLimit(2)
        }
    }

    private var controls: some View { runRow }

    private var runRow: some View {
        HStack(spacing: Space.s10) {
            Pills(
                items: [.init(value: 5, title: "5"), .init(value: 10, title: "10"), .init(value: 20, title: "20")],
                selection: $attemptsPerProbe, fill: false
            )
            .disabled(runner.isRunning)
            .fixedSize()

            if runner.isRunning {
                BugeyeButton(title: "Cancel", kind: .outline, small: true) { runner.cancel() }.fixedSize()
            } else {
                BugeyeButton(title: "Run", symbol: "play.fill", small: true, identifier: "bugeye.connectivity.run") {
                    guard let host = targetHost else { return }
                    Task { await runner.run(host: host, attemptsPerProbe: attemptsPerProbe) }
                }
                .fixedSize()
                .disabled(targetHost == nil)
            }
        }
    }

    private var reportRow: some View {
        HStack(spacing: Space.s8) {
            BarButton(
                symbol: "doc.on.doc", label: copier.copied == nil ? "Copy report" : "Copied",
                copied: copier.copied != nil, action: copyReport
            )
            .disabled(!canShare).opacity(canShare ? 1 : 0.4)
            BarButton(symbol: "square.and.arrow.up", label: "Share report") {
                OverlayPresenter.shared.share(text: runner.report())
            }
            .disabled(!canShare).opacity(canShare ? 1 : 0.4)
        }
    }

    private var canShare: Bool { !runner.attempts.isEmpty && !runner.isRunning }

    // Results belong to the host that was run; once the field moves on they are marked, not trusted.
    private var stale: Bool { canShare && runner.host != targetHost }

    private var staleNote: some View {
        Text("These results are for \(runner.host). Run again for \(targetHost ?? "the new host").")
            .font(.bugeye(.supporting))
            .foregroundColor(BugeyeTheme.warningText)
    }

    private var statusRow: some View {
        HStack(spacing: 8) {
            if runner.isRunning {
                ProgressView().tint(BugeyeTheme.accentText)
            }
            Text(stale ? "Last run: \(runner.host), \(runner.status)" : runner.status)
                .font(.bugeye(.body))
                .foregroundColor(BugeyeTheme.textSecondary)
        }
    }

    private var environmentCard: some View {
        card {
            ForEach(runner.environment, id: \.self) { line in
                Text(line)
                    .font(.bugeye(.mono))
                    .foregroundColor(BugeyeTheme.textPrimary)
            }
            Text("Resolved IPs (\(runner.resolvedIPs.count)): \(runner.resolvedIPs.joined(separator: ", "))")
                .font(.bugeye(.mono))
                .foregroundColor(BugeyeTheme.textSecondary)
        }
    }

    private var summaryCard: some View {
        card {
            Text("Summary")
                .font(.bugeye(.bodyStrong))
                .foregroundColor(BugeyeTheme.textPrimary)
            ForEach(runner.tallyByKind()) { tally in
                tallyRow(tally.id, tally)
            }
            let appIPs = runner.tallyByIP(kind: .realPath)
            if !appIPs.isEmpty {
                Text("URLSession path — by IP it landed on")
                    .font(.bugeye(.supporting))
                    .foregroundColor(BugeyeTheme.textSecondary)
                    .padding(.top, 4)
                ForEach(appIPs) { tallyRow($0.id, $0) }
            }
            let appIPs12 = runner.tallyByIP(kind: .realPathTLS12)
            if !appIPs12.isEmpty {
                Text("URLSession path, TLS 1.2 cap — by IP it landed on")
                    .font(.bugeye(.supporting))
                    .foregroundColor(BugeyeTheme.textSecondary)
                    .padding(.top, 4)
                ForEach(appIPs12) { tallyRow($0.id, $0) }
            }
            let byBlock = runner.perPrefixComparison()
            if byBlock.count > 1 {
                Text("Direct dial — by address block")
                    .font(.bugeye(.supporting))
                    .foregroundColor(BugeyeTheme.textSecondary)
                    .padding(.top, 4)
                ForEach(byBlock) { row in
                    HStack {
                        Text(row.id)
                            .font(.bugeye(.mono))
                            .foregroundColor(BugeyeTheme.textPrimary)
                        Spacer()
                        Text("1.3 " + row.tls13.text)
                            .font(.bugeye(.mono, .semibold))
                            .foregroundColor(
                                row.tls13.allGood
                                    ? BugeyeTheme.successText
                                    : (row.tls13.ok == 0 ? BugeyeTheme.dangerText : BugeyeTheme.warningText))
                        Text("1.2 " + row.tls12.text)
                            .font(.bugeye(.mono, .semibold))
                            .foregroundColor(
                                row.tls12.allGood
                                    ? BugeyeTheme.successText
                                    : (row.tls12.ok == 0 ? BugeyeTheme.dangerText : BugeyeTheme.warningText))
                    }
                }
            }
            let comparison = runner.perIPComparison()
            if !comparison.isEmpty {
                Text("Direct dial — same IP, TLS 1.3 vs TLS 1.2")
                    .font(.bugeye(.supporting))
                    .foregroundColor(BugeyeTheme.textSecondary)
                    .padding(.top, 4)
                ForEach(comparison) { row in
                    HStack {
                        Text(row.id)
                            .font(.bugeye(.mono))
                            .foregroundColor(BugeyeTheme.textPrimary)
                            .lineLimit(1)
                        Spacer()
                        Text("1.3 " + row.tls13.text)
                            .font(.bugeye(.mono, .semibold))
                            .foregroundColor(
                                row.tls13.allGood
                                    ? BugeyeTheme.successText
                                    : (row.tls13.ok == 0 ? BugeyeTheme.dangerText : BugeyeTheme.warningText))
                        Text("1.2 " + row.tls12.text)
                            .font(.bugeye(.mono, .semibold))
                            .foregroundColor(
                                row.tls12.allGood
                                    ? BugeyeTheme.successText
                                    : (row.tls12.ok == 0 ? BugeyeTheme.dangerText : BugeyeTheme.warningText))
                    }
                }
            }
        }
    }

    private func tallyRow(_ label: String, _ tally: ConnectivityRunner.Tally) -> some View {
        HStack {
            Text(label)
                .font(.bugeye(.mono))
                .foregroundColor(BugeyeTheme.textPrimary)
                .lineLimit(1)
            Spacer()
            Text(tally.text)
                .font(.bugeye(.mono, .semibold))
                .foregroundColor(
                    tally.allGood
                        ? BugeyeTheme.successText : (tally.ok == 0 ? BugeyeTheme.dangerText : BugeyeTheme.warningText))
        }
    }

    private var attemptsList: some View {
        card {
            Text("Attempts")
                .font(.bugeye(.bodyStrong))
                .foregroundColor(BugeyeTheme.textPrimary)
            ForEach(ProbeItem.items(runner.attempts)) { item in
                switch item {
                case .single(let attempt):
                    attemptRow(attempt)
                case .failureGroup(_, _, let attempts):
                    failureGroupRow(item, attempts)
                }
                Divider().background(BugeyeTheme.subtle)
            }
        }
    }

    private func attemptRow(_ attempt: ProbeAttempt, showError: Bool = true) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack(spacing: 6) {
                Text("#\(attempt.index)")
                    .foregroundColor(BugeyeTheme.textSecondary)
                Text(attempt.kind.short)
                    .foregroundColor(BugeyeTheme.accentText)
                Text(attempt.remoteIP ?? attempt.target)
                    .foregroundColor(BugeyeTheme.textPrimary)
                    .lineLimit(1)
                Spacer()
                Text(formatDuration(ms: attempt.ms))
                    .foregroundColor(BugeyeTheme.textSecondary)
                Image(systemName: attempt.ok ? "checkmark.circle.fill" : "xmark.octagon.fill")
                    .foregroundColor(attempt.ok ? BugeyeTheme.successText : BugeyeTheme.dangerText)
            }
            .font(.bugeye(.mono))
            Text(showError ? (attempt.error ?? attempt.detail) : attempt.detail)
                .font(.bugeye(.mono))
                .foregroundColor(attempt.ok ? BugeyeTheme.textSecondary : BugeyeTheme.dangerText)
                .lineLimit(3)
            if showError, attempt.error != nil, !attempt.detail.isEmpty {
                Text(attempt.detail)
                    .font(.bugeye(.mono))
                    .foregroundColor(BugeyeTheme.textSecondary)
                    .lineLimit(2)
            }
        }
        .padding(.vertical, 4)
    }

    private func failureGroupRow(_ item: ProbeItem, _ attempts: [ProbeAttempt]) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Button {
                Disclosure.toggle(children: attempts.count, reduced: reduceMotion) {
                    if openGroups.contains(item.id) { openGroups.remove(item.id) } else { openGroups.insert(item.id) }
                }
            } label: {
                HStack {
                    Text(item.groupTitle)
                        .font(.bugeye(.mono))
                        .foregroundColor(BugeyeTheme.dangerText)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    DisclosureChevron(open: openGroups.contains(item.id), size: 13)
                        .foregroundColor(BugeyeTheme.textSecondary)
                }
                .padding(.vertical, 4)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            if openGroups.contains(item.id) {
                ForEach(attempts) {
                    attemptRow($0, showError: false).padding(.leading, 12).transition(.unfold(reduced: reduceMotion))
                }
            }
        }
    }

    private func card<Content: View>(@ViewBuilder _ content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: Space.s8) { content() }
            .bugeyeCard(padding: Space.s12)
    }

    private func copyReport() {
        let report = runner.report()
        copier.copy(report, as: "report")
        print(report)
    }
}
