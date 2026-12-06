import SwiftUI

struct ExchangeDetailView: View {
    let transactionId: UUID
    @ObservedObject private var store = TrafficLog.shared
    @ObservedObject private var mockStore = MockBook.shared
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var segment = 0
    @State private var toast: String?
    @State private var mockDraft: MockRule?

    private var transaction: HttpExchange? {
        store.transactions.first { $0.id == transactionId }
    }

    var body: some View {
        Group {
            if let transaction {
                content(for: transaction)
            } else {
                Text("This call was evicted from the capture buffer.")
                    .font(.bugeye(.footnote))
                    .foregroundColor(BugeyeTheme.textSecondary)
                    .padding()
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(BugeyeTheme.background.ignoresSafeArea())
        .navigationBarTitleDisplayMode(.inline)
        .overlay(alignment: .bottom) {
            if let toast {
                Text(toast)
                    .font(.bugeye(.footnote, .semibold))
                    .foregroundColor(BugeyeTheme.onAccent)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(BugeyeTheme.accent)
                    .cornerRadius(18)
                    .padding(.bottom, 24)
            }
        }
        .sheet(item: $mockDraft) { draft in
            MockEditorView(rule: draft) { saved in
                MockBook.shared.upsert(saved)
            }
        }
    }

    private func content(for transaction: HttpExchange) -> some View {
        VStack(spacing: 0) {
            header(transaction)
            SwiftUI.Picker("Part", selection: $segment) {
                Text("Overview").tag(0)
                Text("Request").tag(1)
                Text("Response").tag(2)
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, 16)
            .padding(.vertical, 10)

            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    switch segment {
                    case 0: overview(transaction)
                    case 1:
                        HeaderSection(
                            title: "Request headers", headers: transaction.requestHeaders, onCopy: copyToPasteboard)
                        PayloadViewer(
                            title: "Request body", state: transaction.requestBody,
                            contentType: transaction.requestContentType, onCopy: copyToPasteboard)
                    default:
                        HeaderSection(
                            title: "Response headers", headers: transaction.responseHeaders, onCopy: copyToPasteboard)
                        PayloadViewer(
                            title: "Response body", state: transaction.responseBody,
                            contentType: transaction.responseContentType, onCopy: copyToPasteboard)
                    }
                }
                .padding(.horizontal, 16)
                .padding(.bottom, 24)
            }
        }
        .navigationTitle("\(transaction.method) \(transaction.statusText)")
    }

    private func overview(_ transaction: HttpExchange) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            if transaction.isRedirectHop {
                Banner(
                    text:
                        "Redirect hop. The call carried on to the address in the Location header; the final response is its own row.",
                    color: BugeyeTheme.textSecondary)
            }
            infoRow("URL", transaction.url)
            infoRow("Method", transaction.method)
            infoRow("Status", transaction.statusText + (transaction.state == .failed ? " (failed)" : ""))
            if let error = transaction.errorDescription {
                infoRow("Error", error)
            }
            if let duration = transaction.durationMs {
                infoRow(
                    "Total time",
                    "\(duration) ms"
                        + (transaction.injectedLatencyMs > 0 ? " (injected \(transaction.injectedLatencyMs) ms)" : ""))
            }
            if let toHeaders = transaction.timeToHeadersMs {
                infoRow("Time to headers", "\(toHeaders) ms")
            }
            infoRow("Auth", transaction.authTag)
            infoRow("Request body", transaction.requestBody.summary)
            infoRow("Response body", transaction.responseBody.summary)
            if let rule = transaction.mockRuleName {
                infoRow("Mock rule", rule)
            }
            infoRow("Started", Self.dateFormatter.string(from: transaction.startedAt))
        }
    }

    private func header(_ transaction: HttpExchange) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            (Text(transaction.statusText + " ").foregroundColor(BugeyeTheme.statusColor(for: transaction))
                + Text("\(transaction.method) \(transaction.path)").foregroundColor(BugeyeTheme.textPrimary))
                .font(.footnote.weight(.semibold).monospaced())
                .lineLimit(2)
            Text(transaction.url)
                .font(.caption2.monospaced())
                .foregroundColor(BugeyeTheme.textSecondary)
                .lineLimit(1)
                .truncationMode(.middle)
            actionBar(transaction)
            if let rule = transaction.mockRuleName {
                Text(
                    transaction.mockReachedNetwork
                        ? "Delayed by mock rule “\(rule)” — the call still went to the network."
                        : "Served by mock rule “\(rule)” — never reached the network."
                )
                .font(.bugeye(.caption))
                .foregroundColor(BugeyeTheme.warning)
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, 10)
    }

    private func actionBar(_ transaction: HttpExchange) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            chipGrid([
                ("Copy URL", { copyToPasteboard(transaction.maskedURL, toastText: "URL copied — secrets masked") }),
                (
                    "Copy cURL",
                    { copyToPasteboard(transaction.curlCommand, toastText: "cURL copied — secrets masked") }
                ),
                ("Share cURL", { OverlayPresenter.shared.share(text: transaction.curlCommand) }),
                (
                    "Copy unmasked",
                    {
                        copyToPasteboard(
                            transaction.unmaskedCurlCommand, toastText: "cURL copied — contains live credentials")
                    }
                )
            ])
            primaryAction("Mock this call", icon: "wand.and.stars", identifier: "bugeye.call.mock") {
                mockDraft = MockRule.prefilled(from: transaction)
            }
            if let ruleId = transaction.mockRuleId,
                let rule = mockStore.rules.first(where: { $0.id == ruleId })
            {
                primaryAction(
                    "Edit the mock rule that served this", icon: "slider.horizontal.3",
                    identifier: "bugeye.call.editMock"
                ) {
                    mockDraft = rule
                }
            }
        }
        .padding(8)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(BugeyeTheme.surface)
        .cornerRadius(12)
    }

    /// One row of four, two rows of two at larger sizes, a column at accessibility sizes; chips in a row match heights.
    private func chipGrid(_ chips: [(title: String, action: () -> Void)]) -> some View {
        let perRow = dynamicTypeSize.isAccessibilitySize ? 1 : (dynamicTypeSize > .large ? 2 : 4)
        let rows = stride(from: 0, to: chips.count, by: perRow).map { Array(chips[$0..<min($0 + perRow, chips.count)]) }
        return VStack(spacing: 6) {
            ForEach(rows.indices, id: \.self) { index in
                HStack(spacing: 6) {
                    ForEach(rows[index].indices, id: \.self) { column in
                        chip(rows[index][column].title, action: rows[index][column].action)
                    }
                }
                .fixedSize(horizontal: false, vertical: true)
            }
        }
    }

    private func chip(_ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.bugeye(.caption, .semibold))
                .foregroundColor(BugeyeTheme.accent)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 10)
                .padding(.vertical, 7)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(BugeyeTheme.surfaceRaised)
                .cornerRadius(8)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func primaryAction(
        _ title: String, icon: String, identifier: String,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            Label(title, systemImage: icon)
                .font(.bugeye(.footnote, .semibold))
                .foregroundColor(BugeyeTheme.accent)
                .padding(.horizontal, 4)
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier(identifier)
    }

    private func infoRow(_ label: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(label.uppercased())
                .font(.bugeye(.caption2, .semibold))
                .foregroundColor(BugeyeTheme.textSecondary)
            Text(value)
                .font(.footnote.monospaced())
                .foregroundColor(BugeyeTheme.textPrimary)
                .textSelection(.enabled)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(10)
        .background(BugeyeTheme.surface)
        .cornerRadius(8)
    }

    private func copyToPasteboard(_ value: String, toastText: String) {
        UIPasteboard.general.string = value
        withAnimation { toast = toastText }
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.6) {
            withAnimation { toast = nil }
        }
    }

    private static let dateFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "yyyy-MM-dd HH:mm:ss.SSS"
        return formatter
    }()
}

struct HeaderSection: View {
    let title: String
    let headers: [HeaderPair]
    let onCopy: (String, String) -> Void
    @State private var revealed: Set<Int> = []

    private func isHidden(_ index: Int) -> Bool {
        Redactor.isSensitiveName(headers[index].name) && !revealed.contains(index)
    }

    private func shownValue(_ index: Int) -> String {
        isHidden(index) ? Redactor.mask : headers[index].value
    }

    private var allHeaders: String {
        headers.indices.map { "\(headers[$0].name): \(shownValue($0))" }.joined(separator: "\n")
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text(title.uppercased())
                    .font(.bugeye(.caption2, .semibold))
                    .foregroundColor(BugeyeTheme.textSecondary)
                Spacer()
                if !headers.isEmpty {
                    Button {
                        onCopy(allHeaders, "\(headers.count) headers copied")
                    } label: {
                        Label("Copy all", systemImage: "doc.on.doc")
                            .font(.bugeye(.caption2, .semibold))
                            .foregroundColor(BugeyeTheme.accent)
                    }
                }
            }
            if headers.isEmpty {
                Text("No headers")
                    .font(.bugeye(.footnote))
                    .foregroundColor(BugeyeTheme.textSecondary)
            } else {
                ForEach(headers.indices, id: \.self) { index in
                    Button(action: {
                        if isHidden(index) {
                            revealed.insert(index)
                        } else {
                            let header = headers[index]
                            onCopy(
                                "\(header.name): \(Redactor.isSensitiveName(header.name) ? Redactor.mask : header.value)",
                                "Header copied")
                        }
                    }) {
                        VStack(alignment: .leading, spacing: 1) {
                            Text(headers[index].name)
                                .font(.caption.weight(.semibold).monospaced())
                                .foregroundColor(BugeyeTheme.accent)
                            Text(shownValue(index))
                                .font(.caption.monospaced())
                                .foregroundColor(BugeyeTheme.textPrimary)
                                .multilineTextAlignment(.leading)
                            if isHidden(index) {
                                Text("Tap to reveal")
                                    .font(.bugeye(.caption2))
                                    .foregroundColor(BugeyeTheme.textSecondary)
                            }
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(8)
                        .background(BugeyeTheme.surface)
                        .cornerRadius(6)
                    }
                }
            }
        }
    }
}
