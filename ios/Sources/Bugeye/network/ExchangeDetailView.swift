import SwiftUI

struct ExchangeDetailView: View {
    private enum Part: Hashable { case overview, request, response }

    let transactionId: UUID
    /// Opens Find in body with this text already searched.
    var find = ""
    @ObservedObject private var store = TrafficLog.shared
    @ObservedObject private var mockStore = MockBook.shared
    @State private var part = Part.response
    @StateObject private var copier = Copier()
    @State private var mockDraft: MockRule?
    @State private var mockNote: String?
    /// The footer steps aside while the keyboard is up, so more of the body shows.
    @State private var keyboardUp = false
    @ObservedObject private var tools = ToolRegistry.shared
    /// Ids of the app's call actions whose `matches` took this call.
    @State private var callActions: [String]
    @State private var preparing: String?
    @State private var formLaunch: FormLaunch?

    /// `callActions` is for tests, which need the buttons before the first frame.
    init(transactionId: UUID, find: String = "", callActions: [String] = []) {
        self.transactionId = transactionId
        self.find = find
        _callActions = State(initialValue: callActions)
    }

    private static let shareKey = "share"

    private var transaction: HttpExchange? {
        store.transactions.first { $0.id == transactionId }
    }

    var body: some View {
        Group {
            if let transaction {
                content(for: transaction)
            } else {
                Text("This call was evicted from the capture buffer.")
                    .font(.bugeye(.body)).foregroundColor(BugeyeTheme.textSecondary).padding()
                    .bugeyeScreen(title: "Call")
            }
        }
        .sheet(item: $mockDraft) { draft in
            MockEditorView(rule: draft, bodyNote: mockNote) { saved in
                MockBook.shared.upsert(saved)
            }
        }
    }

    private func content(for call: HttpExchange) -> some View {
        VStack(spacing: 0) {
            ScrollViewReader { scroller in
                ScrollView {
                    bodyStack(call, scroller: scroller)
                }
                .dismissesKeyboardOnScroll()
            }
            if !keyboardUp {
                FooterBar {
                    // Side by side when every title fits whole, else stacked over Mock this call.
                    ViewThatFits(in: .horizontal) {
                        HStack(spacing: Space.s12) { footerButtons(call) }
                        VStack(spacing: Space.s8) { footerButtons(call) }
                    }
                }
            }
        }
        .task(id: matchKey(call)) { await matchCallActions(call) }
        .pushedDetail(item: $formLaunch) { launch in ToolFormView(formId: launch.formId, launch: launch) }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillShowNotification)) { _ in
            keyboardUp = true
        }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillHideNotification)) { _ in
            keyboardUp = false
        }
        .bugeyeScreen(
            title: call.path, subtitle: "\(call.method) · \(Self.timeFormatter.string(from: call.startedAt))"
        ) {
            shareMenu(call)
        }
    }

    // MARK: Call actions

    @ViewBuilder
    private func footerButtons(_ call: HttpExchange) -> some View {
        ForEach(shownCallActions, id: \.id) { action in
            BugeyeButton(
                title: preparing == action.id ? "Opening…" : action.title, symbol: "square.and.pencil", kind: .outline,
                identifier: "bugeye.call.action.\(action.id)"
            ) { open(action, for: call) }
            .disabled(preparing != nil)
        }
        BugeyeButton(title: "Mock this call", symbol: "checklist", identifier: "bugeye.call.mock") {
            mockNote = MockRule.prefillNote(for: call)
            mockDraft = MockRule.prefilled(from: call)
        }
    }

    /// Matched actions still registered, with their form.
    private var shownCallActions: [ToolItem] {
        callActions.compactMap { id in
            guard let action = tools.items.first(where: { $0.id == id }),
                case .callAction(let form, _, _) = action.kind, tools.items.contains(where: { $0.id == form })
            else { return nil }
            return action
        }
    }

    private func matchKey(_ call: HttpExchange) -> String {
        let actions = tools.items.compactMap { item -> String? in
            if case .callAction(let form, _, _) = item.kind { return "\(item.id)>\(form)" }
            return nil
        }
        return "\(call.id)|\(call.state)|\(actions.joined(separator: ","))"
    }

    private func matchCallActions(_ call: HttpExchange) async {
        guard let info = CallInfo(call) else { return }
        let matched = await CallActions.matching(info, among: tools.items)
        guard !Task.isCancelled else { return }
        callActions = matched.map(\.id)
    }

    private func open(_ action: ToolItem, for call: HttpExchange) {
        guard preparing == nil, let info = CallInfo(call) else { return }
        preparing = action.id
        Task { @MainActor in
            let launch = await CallActions.launch(action, for: info)
            preparing = nil
            formLaunch = launch
        }
    }

    /// Lazy, so the body's find field can pin under the top bar.
    private func bodyStack(_ call: HttpExchange, scroller: ScrollViewProxy) -> some View {
        LazyVStack(alignment: .leading, spacing: Space.s16, pinnedViews: [.sectionHeaders]) {
            summary(call)
            Pills(
                items: [
                    .init(value: .overview, title: "Overview"), .init(value: .request, title: "Request"),
                    .init(value: .response, title: "Response")
                ], selection: $part)
            switch part {
            case .overview: overview(call)
            case .request:
                PayloadViewer(
                    title: "Request body", state: call.requestBody, contentType: call.requestContentType,
                    cacheKey: "\(call.id)/request", scroller: scroller, find: find, copier: copier)
                HeaderSection(title: "Request headers", headers: call.requestHeaders, copier: copier)
            case .response:
                PayloadViewer(
                    title: "Response body", state: call.responseBody, contentType: call.responseContentType,
                    cacheKey: "\(call.id)/response", scroller: scroller, find: find, copier: copier)
                HeaderSection(title: "Response headers", headers: call.responseHeaders, copier: copier)
            }
        }
        .padding(.horizontal, Space.gutter).padding(.bottom, Space.s24)
    }

    // MARK: Header

    private func summary(_ call: HttpExchange) -> some View {
        VStack(alignment: .leading, spacing: Space.s12) {
            HStack(spacing: Space.s12) {
                StatusTile(text: call.statusText, kind: tileKind(call), size: 48, inFlight: call.state == .inFlight)
                VStack(alignment: .leading, spacing: Space.s2) {
                    Text(statusTitle(call)).font(.bugeye(.bodyStrong)).foregroundColor(BugeyeTheme.textPrimary)
                        .lineLimit(2)
                    Text(call.host).font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary).lineLimit(1)
                }
                Spacer(minLength: 0)
            }
            StatsStrip(
                cells: [
                    .init(
                        value: call.durationMs.map { formatDuration(ms: $0) } ?? "—", label: "Duration",
                        detail: call.durationMs.map { "\(Self.number($0)) ms" }),
                    .init(
                        value: HttpExchange.formatBytes(call.responseBody.byteCount), label: "Size",
                        detail: "\(Self.number(call.responseBody.byteCount)) bytes"),
                    .init(
                        value: Self.timeFormatter.string(from: call.startedAt), label: "Time",
                        detail: Self.isoFormatter.string(from: call.startedAt))
                ], inCard: true)
            if let rule = call.mockRuleName {
                Callout(
                    symbol: "checklist", tone: .accent,
                    title: call.mockReachedNetwork ? "Delayed by “\(rule)”" : "Served by “\(rule)”",
                    message: call.mockReachedNetwork
                        ? "The call still went to the network." : "Never reached the network.",
                    linkTitle: editableRule(call) == nil ? nil : "Edit"
                ) {
                    mockNote = nil
                    mockDraft = editableRule(call)
                }
            }
        }
        .bugeyeCard()
    }

    private static func hopMessage(_ call: HttpExchange) -> String {
        switch call.statusCode {
        case 401: return "The server asked for credentials, and the call was sent again with them."
        case 407: return "The proxy asked for credentials, and the call was sent again with them."
        default:
            return "The call carried on to the address in the Location header; the final response is its own row."
        }
    }

    private func editableRule(_ call: HttpExchange) -> MockRule? {
        call.mockRuleId.flatMap { id in mockStore.rules.first { $0.id == id } }
    }

    private func tileKind(_ call: HttpExchange) -> StatusTile.Kind {
        if call.isFailure { return .failure }
        if call.isMocked { return .mocked }
        return .neutral
    }

    private func statusTitle(_ call: HttpExchange) -> String {
        if let error = call.errorDescription { return error }
        if let code = call.statusCode {
            let phrase = call.reasonPhrase.flatMap { $0.isEmpty ? nil : $0 }
            return phrase ?? ReasonPhrase.of(code)
        }
        return call.state == .inFlight ? "In flight" : "No response"
    }

    // MARK: Menu

    private func shareMenu(_ call: HttpExchange) -> some View {
        Menu {
            Button {
                copier.copy(call.curlCommand, as: Self.shareKey)
            } label: {
                Label("Copy cURL", systemImage: "terminal")
            }
            Button {
                copier.copy(call.maskedURL, as: Self.shareKey)
            } label: {
                Label("Copy URL", systemImage: "link")
            }
            if let body = call.responseBody.capturedText {
                Button {
                    copier.copy(
                        Redactor.maskBody(body, contentType: call.responseContentType), as: Self.shareKey)
                } label: {
                    Label("Copy response", systemImage: "doc.on.doc")
                }
            }
            Button {
                OverlayPresenter.shared.share(text: call.curlCommand)
            } label: {
                Label("Share call", systemImage: "square.and.arrow.up")
            }
            Divider()
            Button {
                copier.copy(call.unmaskedCurlCommand, as: Self.shareKey)
            } label: {
                Label("Copy cURL, unmasked", systemImage: "exclamationmark.triangle")
            }
        } label: {
            CopyGlyph(symbol: "square.and.arrow.up", copied: copier.isCopied(Self.shareKey))
                .frame(width: Space.touch, height: Space.touch).contentShape(Rectangle())
        }
        .accessibilityLabel("Share")
        .accessibilityIdentifier("bugeye.call.share")
    }

    // MARK: Overview

    private func overview(_ call: HttpExchange) -> some View {
        VStack(alignment: .leading, spacing: Space.s16) {
            if let hop = call.hopLabel {
                Callout(
                    symbol: "arrow.triangle.turn.up.right.diamond", tone: .blue, title: hop,
                    message: Self.hopMessage(call))
            }
            InfoCard(rows: infoRows(call), copiedLabel: copier.copied) { label, value in
                copier.copy(value, as: label)
            }
        }
    }

    private func infoRows(_ call: HttpExchange) -> [InfoItem] {
        var rows = [
            InfoItem(label: "URL", value: call.url, mono: true),
            InfoItem(label: "Method", value: call.method),
            InfoItem(label: "Status", value: call.statusText + (call.state == .failed ? " (failed)" : ""))
        ]
        if let error = call.errorDescription { rows.append(InfoItem(label: "Error", value: error)) }
        if let duration = call.durationMs {
            rows.append(
                InfoItem(
                    label: "Total time",
                    value: formatDuration(ms: duration)
                        + (call.injectedLatencyMs > 0
                            ? " (injected \(formatDuration(ms: call.injectedLatencyMs)))" : "")))
        }
        if let toHeaders = call.timeToHeadersMs {
            rows.append(InfoItem(label: "To headers", value: formatDuration(ms: toHeaders)))
        }
        rows.append(InfoItem(label: "Auth", value: call.authTag))
        rows.append(InfoItem(label: "Request body", value: call.requestBody.summary))
        rows.append(InfoItem(label: "Response body", value: call.responseBody.summary))
        if let rule = call.mockRuleName { rows.append(InfoItem(label: "Mock rule", value: rule)) }
        rows.append(InfoItem(label: "Started", value: Self.dateFormatter.string(from: call.startedAt)))
        return rows
    }

    private static func number(_ value: Int) -> String {
        NumberFormatter.localizedString(from: NSNumber(value: value), number: .decimal)
    }

    private static let timeFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "HH:mm:ss"
        return formatter
    }()

    private static let dateFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "yyyy-MM-dd HH:mm:ss.SSS"
        return formatter
    }()

    private static let isoFormatter: ISO8601DateFormatter = {
        let formatter = ISO8601DateFormatter()
        formatter.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return formatter
    }()
}

/// A section of headers: name over value, tap to copy (a secret reveals first).
struct HeaderSection: View {
    let title: String
    let headers: [HeaderPair]
    @ObservedObject var copier: Copier
    @State private var revealed: Set<Int> = []
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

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
        VStack(alignment: .leading, spacing: Space.s12) {
            SectionHeader(title: title) {
                if !headers.isEmpty {
                    CopyButton(label: "Copy all", copied: copier.isCopied("all")) {
                        copier.copy(allHeaders, as: "all")
                    }
                }
            }
            if headers.isEmpty {
                Text("No headers").font(.bugeye(.body)).foregroundColor(BugeyeTheme.textSecondary)
            } else {
                ListCard {
                    DividedRows(data: headers.indices.map { Row(id: $0) }) { row in
                        let index = row.id
                        Button {
                            if isHidden(index) {
                                revealed.insert(index)
                            } else {
                                let header = headers[index]
                                copier.copy(
                                    "\(header.name): \(Redactor.isSensitiveName(header.name) ? Redactor.mask : header.value)",
                                    as: "header\(index)")
                            }
                        } label: {
                            VStack(alignment: .leading, spacing: Space.s2) {
                                HStack {
                                    Text(headers[index].name).font(.bugeye(.supportingStrong))
                                        .foregroundColor(BugeyeTheme.textSecondary)
                                    Spacer(minLength: Space.s8)
                                    if copier.isCopied("header\(index)") {
                                        Label("Copied", systemImage: "checkmark").font(.bugeye(.supportingStrong))
                                            .foregroundColor(BugeyeTheme.accentText)
                                            .transition(.copySwap(reduced: reduceMotion))
                                    }
                                }
                                .animation(
                                    Motion.respecting(reduceMotion, Motion.spatialFast), value: copier.copied)
                                Text(shownValue(index)).font(.bugeye(.mono)).foregroundColor(BugeyeTheme.textPrimary)
                                    .multilineTextAlignment(.leading)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.horizontal, Space.s16).padding(.vertical, Space.s10)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityHint(isHidden(index) ? "Tap to reveal" : "Tap to copy")
                    }
                }
            }
        }
    }

    private struct Row: Identifiable { let id: Int }
}
