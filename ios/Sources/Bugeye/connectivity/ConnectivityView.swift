import SwiftUI

struct ConnectivityView: View {
    @StateObject private var runner = ConnectivityRunner()
    @State private var selection = ConnectivityView.customTag
    @State private var customTarget = ""
    @State private var attemptsPerProbe = 10
    @State private var copied = false
    @State private var openGroups = Set<String>()
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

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
            VStack(alignment: .leading, spacing: 14) {
                targetSection
                controls
                if stale { staleNote }
                statusRow
                if !runner.environment.isEmpty { environmentCard }
                if runner.attempts.isEmpty && !runner.isRunning {
                    Text("Run a test to see how this device reaches the host.")
                        .font(.bugeye(.footnote))
                        .foregroundColor(BugeyeTheme.textSecondary)
                }
                if !runner.attempts.isEmpty {
                    summaryCard
                    attemptsList
                }
            }
            .padding(16)
        }
        .background(BugeyeTheme.background)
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
                        .font(.bugeye(.footnote, .semibold))
                        .foregroundColor(BugeyeTheme.accent)
                }
                .disabled(runner.isRunning)
            }
            if selection == Self.customTag {
                TextField("", text: $customTarget)
                    .placeholder(shown: customTarget.isEmpty, text: "Paste a URL or a host")
                    .foregroundColor(BugeyeTheme.textPrimary)
                    .tint(BugeyeTheme.accent)
                    .autocapitalization(.none)
                    .disableAutocorrection(true)
                    .keyboardType(.URL)
                    .padding(10)
                    .background(BugeyeTheme.surface)
                    .cornerRadius(10)
            }
            Text(targetHost ?? "No valid host")
                .font(.system(size: 12, design: .monospaced))
                .foregroundColor(targetHost == nil ? .red : BugeyeTheme.textSecondary)
                .lineLimit(2)
        }
    }

    private var controls: some View {
        // Labels never break mid-word: they stay on one line and the row stacks when there is no room.
        Group {
            if dynamicTypeSize >= .xxLarge {
                VStack(alignment: .leading, spacing: 10) {
                    runRow
                    reportRow
                }
            } else {
                HStack(spacing: 10) {
                    runRow
                    Spacer(minLength: 0)
                    reportRow
                }
            }
        }
        .foregroundColor(BugeyeTheme.textPrimary)
    }

    private var runRow: some View {
        HStack(spacing: 10) {
            SwiftUI.Picker("Attempts", selection: $attemptsPerProbe) {
                Text("5").tag(5)
                Text("10").tag(10)
                Text("20").tag(20)
            }
            .pickerStyle(.segmented)
            .frame(width: 130)
            .disabled(runner.isRunning)

            if runner.isRunning {
                Button("Cancel") { runner.cancel() }
                    .buttonStyle(.bordered)
                    .tint(.red)
                    .lineLimit(1)
                    .fixedSize()
            } else {
                Button("Run") {
                    guard let host = targetHost else { return }
                    copied = false
                    Task { await runner.run(host: host, attemptsPerProbe: attemptsPerProbe) }
                }
                .buttonStyle(.borderedProminent)
                .tint(BugeyeTheme.accent)
                .lineLimit(1)
                .fixedSize()
                .disabled(targetHost == nil)
            }
        }
    }

    private var reportRow: some View {
        HStack(spacing: 10) {
            Button(action: copyReport) {
                Label(copied ? "Copied" : "Copy", systemImage: copied ? "checkmark" : "doc.on.doc")
            }
            .buttonStyle(.bordered)
            .lineLimit(1)
            .fixedSize()
            .disabled(!canShare)
            .opacity(canShare ? 1 : 0.4)

            Button(action: { OverlayPresenter.shared.share(text: runner.report()) }) {
                Image(systemName: "square.and.arrow.up")
            }
            .buttonStyle(.bordered)
            .fixedSize()
            .disabled(!canShare)
            .opacity(canShare ? 1 : 0.4)
        }
    }

    private var canShare: Bool { !runner.attempts.isEmpty && !runner.isRunning }

    // Results belong to the host that was run; once the field moves on they are marked, not trusted.
    private var stale: Bool { canShare && runner.host != targetHost }

    private var staleNote: some View {
        Text("These results are for \(runner.host). Run again for \(targetHost ?? "the new host").")
            .font(.bugeye(.caption))
            .foregroundColor(BugeyeTheme.burst)
    }

    private var statusRow: some View {
        HStack(spacing: 8) {
            if runner.isRunning {
                ProgressView().tint(BugeyeTheme.accent)
            }
            Text(stale ? "Last run: \(runner.host), \(runner.status)" : runner.status)
                .font(.bugeye(.footnote))
                .foregroundColor(BugeyeTheme.textSecondary)
        }
    }

    private var environmentCard: some View {
        card {
            ForEach(runner.environment, id: \.self) { line in
                Text(line)
                    .font(.system(size: 12, design: .monospaced))
                    .foregroundColor(BugeyeTheme.textPrimary)
            }
            Text("Resolved IPs (\(runner.resolvedIPs.count)): \(runner.resolvedIPs.joined(separator: ", "))")
                .font(.system(size: 12, design: .monospaced))
                .foregroundColor(BugeyeTheme.textSecondary)
        }
    }

    private var summaryCard: some View {
        card {
            Text("Summary")
                .font(.bugeye(.footnote, .semibold))
                .foregroundColor(BugeyeTheme.textPrimary)
            ForEach(runner.tallyByKind()) { tally in
                tallyRow(tally.id, tally)
            }
            let appIPs = runner.tallyByIP(kind: .realPath)
            if !appIPs.isEmpty {
                Text("URLSession path — by IP it landed on")
                    .font(.bugeye(.caption))
                    .foregroundColor(BugeyeTheme.textSecondary)
                    .padding(.top, 4)
                ForEach(appIPs) { tallyRow($0.id, $0) }
            }
            let appIPs12 = runner.tallyByIP(kind: .realPathTLS12)
            if !appIPs12.isEmpty {
                Text("URLSession path, TLS 1.2 cap — by IP it landed on")
                    .font(.bugeye(.caption))
                    .foregroundColor(BugeyeTheme.textSecondary)
                    .padding(.top, 4)
                ForEach(appIPs12) { tallyRow($0.id, $0) }
            }
            let byBlock = runner.perPrefixComparison()
            if byBlock.count > 1 {
                Text("Direct dial — by address block")
                    .font(.bugeye(.caption))
                    .foregroundColor(BugeyeTheme.textSecondary)
                    .padding(.top, 4)
                ForEach(byBlock) { row in
                    HStack {
                        Text(row.id)
                            .font(.system(size: 12, design: .monospaced))
                            .foregroundColor(BugeyeTheme.textPrimary)
                        Spacer()
                        Text("1.3 " + row.tls13.text)
                            .font(.system(size: 12, weight: .semibold, design: .monospaced))
                            .foregroundColor(row.tls13.allGood ? .green : (row.tls13.ok == 0 ? .red : .orange))
                        Text("1.2 " + row.tls12.text)
                            .font(.system(size: 12, weight: .semibold, design: .monospaced))
                            .foregroundColor(row.tls12.allGood ? .green : (row.tls12.ok == 0 ? .red : .orange))
                    }
                }
            }
            let comparison = runner.perIPComparison()
            if !comparison.isEmpty {
                Text("Direct dial — same IP, TLS 1.3 vs TLS 1.2")
                    .font(.bugeye(.caption))
                    .foregroundColor(BugeyeTheme.textSecondary)
                    .padding(.top, 4)
                ForEach(comparison) { row in
                    HStack {
                        Text(row.id)
                            .font(.system(size: 12, design: .monospaced))
                            .foregroundColor(BugeyeTheme.textPrimary)
                            .lineLimit(1)
                        Spacer()
                        Text("1.3 " + row.tls13.text)
                            .font(.system(size: 12, weight: .semibold, design: .monospaced))
                            .foregroundColor(row.tls13.allGood ? .green : (row.tls13.ok == 0 ? .red : .orange))
                        Text("1.2 " + row.tls12.text)
                            .font(.system(size: 12, weight: .semibold, design: .monospaced))
                            .foregroundColor(row.tls12.allGood ? .green : (row.tls12.ok == 0 ? .red : .orange))
                    }
                }
            }
        }
    }

    private func tallyRow(_ label: String, _ tally: ConnectivityRunner.Tally) -> some View {
        HStack {
            Text(label)
                .font(.system(size: 12, design: .monospaced))
                .foregroundColor(BugeyeTheme.textPrimary)
                .lineLimit(1)
            Spacer()
            Text(tally.text)
                .font(.system(size: 12, weight: .semibold, design: .monospaced))
                .foregroundColor(tally.allGood ? .green : (tally.ok == 0 ? .red : .orange))
        }
    }

    private var attemptsList: some View {
        card {
            Text("Attempts")
                .font(.bugeye(.footnote, .semibold))
                .foregroundColor(BugeyeTheme.textPrimary)
            ForEach(ProbeItem.items(runner.attempts)) { item in
                switch item {
                case .single(let attempt):
                    attemptRow(attempt)
                case .failureGroup(_, _, let attempts):
                    failureGroupRow(item, attempts)
                }
                Divider().background(BugeyeTheme.surfaceRaised)
            }
        }
    }

    private func attemptRow(_ attempt: ProbeAttempt, showError: Bool = true) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack(spacing: 6) {
                Text("#\(attempt.index)")
                    .foregroundColor(BugeyeTheme.textSecondary)
                Text(attempt.kind.short)
                    .foregroundColor(BugeyeTheme.accent)
                Text(attempt.remoteIP ?? attempt.target)
                    .foregroundColor(BugeyeTheme.textPrimary)
                    .lineLimit(1)
                Spacer()
                Text("\(attempt.ms)ms")
                    .foregroundColor(BugeyeTheme.textSecondary)
                Image(systemName: attempt.ok ? "checkmark.circle.fill" : "xmark.octagon.fill")
                    .foregroundColor(attempt.ok ? .green : .red)
            }
            .font(.system(size: 12, design: .monospaced))
            Text(showError ? (attempt.error ?? attempt.detail) : attempt.detail)
                .font(.system(size: 11, design: .monospaced))
                .foregroundColor(attempt.ok ? BugeyeTheme.textSecondary : .red)
                .lineLimit(3)
            if showError, attempt.error != nil, !attempt.detail.isEmpty {
                Text(attempt.detail)
                    .font(.system(size: 11, design: .monospaced))
                    .foregroundColor(BugeyeTheme.textSecondary)
                    .lineLimit(2)
            }
        }
        .padding(.vertical, 4)
    }

    private func failureGroupRow(_ item: ProbeItem, _ attempts: [ProbeAttempt]) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Button {
                if openGroups.contains(item.id) { openGroups.remove(item.id) } else { openGroups.insert(item.id) }
            } label: {
                HStack {
                    Text(item.groupTitle)
                        .font(.system(size: 12, design: .monospaced))
                        .foregroundColor(.red)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    Image(systemName: openGroups.contains(item.id) ? "chevron.up" : "chevron.down")
                        .font(.bugeye(.caption))
                        .foregroundColor(BugeyeTheme.textSecondary)
                }
                .padding(.vertical, 4)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            if openGroups.contains(item.id) {
                ForEach(attempts) { attemptRow($0, showError: false).padding(.leading, 12) }
            }
        }
    }

    private func card<Content: View>(@ViewBuilder _ content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 6) { content() }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(12)
            .background(BugeyeTheme.surface)
            .cornerRadius(10)
    }

    private func copyReport() {
        let report = runner.report()
        UIPasteboard.general.string = report
        print(report)
        copied = true
    }
}
