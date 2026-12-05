import SwiftUI

struct ConnectivityView: View {
    @StateObject private var runner = ConnectivityRunner()
    @State private var selection = ConnectivityView.customTag
    @State private var customTarget = ""
    @State private var attemptsPerProbe = 10
    @State private var copied = false

    private static let customTag = "__custom__"
    private let hosts = BugeyeConfig.shared.probeHosts

    private var targetHost: String? {
        selection == Self.customTag ? ConnectivityRunner.host(from: customTarget) : selection
    }

    init() {
        _selection = State(initialValue: BugeyeConfig.shared.probeHosts.first ?? ConnectivityView.customTag)
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                targetSection
                controls
                statusRow
                if !runner.environment.isEmpty { environmentCard }
                if !runner.attempts.isEmpty {
                    summaryCard
                    attemptsList
                }
            }
            .padding(16)
        }
        .background(BugeyeTheme.background)
    }

    // MARK: - Sections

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
                        .font(.footnote.weight(.semibold))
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
            } else {
                Button("Run") {
                    guard let host = targetHost else { return }
                    copied = false
                    Task { await runner.run(host: host, attemptsPerProbe: attemptsPerProbe) }
                }
                .buttonStyle(.borderedProminent)
                .tint(BugeyeTheme.accent)
                .disabled(targetHost == nil)
            }

            Spacer()

            Button(action: copyReport) {
                Label(copied ? "Copied" : "Copy", systemImage: copied ? "checkmark" : "doc.on.doc")
            }
            .buttonStyle(.bordered)
            .disabled(runner.attempts.isEmpty || runner.isRunning)

            Button(action: { OverlayPresenter.shared.share(text: runner.report()) }) {
                Image(systemName: "square.and.arrow.up")
            }
            .buttonStyle(.bordered)
            .disabled(runner.attempts.isEmpty || runner.isRunning)
        }
        .foregroundColor(BugeyeTheme.textPrimary)
    }

    private var statusRow: some View {
        HStack(spacing: 8) {
            if runner.isRunning {
                ProgressView().tint(BugeyeTheme.accent)
            }
            Text(runner.status)
                .font(.system(size: 13))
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
                .font(.system(size: 13, weight: .semibold))
                .foregroundColor(BugeyeTheme.textPrimary)
            ForEach(runner.tallyByKind()) { tally in
                tallyRow(tally.id, tally)
            }
            let appIPs = runner.tallyByIP(kind: .realPath)
            if !appIPs.isEmpty {
                Text("URLSession path — by IP it landed on")
                    .font(.system(size: 12))
                    .foregroundColor(BugeyeTheme.textSecondary)
                    .padding(.top, 4)
                ForEach(appIPs) { tallyRow($0.id, $0) }
            }
            let appIPs12 = runner.tallyByIP(kind: .realPathTLS12)
            if !appIPs12.isEmpty {
                Text("URLSession path, TLS 1.2 cap — by IP it landed on")
                    .font(.system(size: 12))
                    .foregroundColor(BugeyeTheme.textSecondary)
                    .padding(.top, 4)
                ForEach(appIPs12) { tallyRow($0.id, $0) }
            }
            let byBlock = runner.perPrefixComparison()
            if byBlock.count > 1 {
                Text("Direct dial — by address block")
                    .font(.system(size: 12))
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
                    .font(.system(size: 12))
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
                .font(.system(size: 13, weight: .semibold))
                .foregroundColor(BugeyeTheme.textPrimary)
            ForEach(runner.attempts) { attempt in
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
                    Text(attempt.error ?? attempt.detail)
                        .font(.system(size: 11, design: .monospaced))
                        .foregroundColor(attempt.ok ? BugeyeTheme.textSecondary : .red)
                        .lineLimit(3)
                    if attempt.error != nil, !attempt.detail.isEmpty {
                        Text(attempt.detail)
                            .font(.system(size: 11, design: .monospaced))
                            .foregroundColor(BugeyeTheme.textSecondary)
                            .lineLimit(2)
                    }
                }
                .padding(.vertical, 4)
                Divider().background(BugeyeTheme.surfaceRaised)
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
