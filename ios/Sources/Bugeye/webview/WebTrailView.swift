import SwiftUI

struct WebTrailView: View {
    @ObservedObject private var store = WebTrail.shared
    @State private var query = ""
    @State private var selected: SelectedVisit?
    @State private var confirmingClear = false

    private struct SelectedVisit: Identifiable { let id: UUID }

    private var filtered: [WebVisit] {
        store.sessions.filter { $0.matches(query: query) }
    }

    var body: some View {
        VStack(spacing: 0) {
            SearchField(text: $query, placeholder: "Search URL, title or storage")
            HStack {
                Text("\(filtered.count) of \(store.sessions.count) sessions · last \(WebTrail.maxSessions) · persisted")
                    .font(.bugeye(.caption))
                    .foregroundColor(BugeyeTheme.textSecondary)
                Spacer()
                Button("Clear") { confirmingClear = true }
                    .font(.bugeye(.caption, .semibold))
                    .foregroundColor(store.sessions.isEmpty ? BugeyeTheme.textSecondary : BugeyeTheme.accent)
                    .disabled(store.sessions.isEmpty)
            }
            .padding(.horizontal, 16)
            .padding(.bottom, 6)

            ReadOnlyNotice(reason: store.readOnlyReason)
                .padding(.horizontal, 16)
                .padding(.bottom, 6)

            if filtered.isEmpty {
                EmptyState(
                    systemImage: "safari",
                    title: query.isEmpty ? "No WebViews opened yet" : "No matches",
                    message: query.isEmpty
                        ? "Open any web screen — reschedule, referral, onboarding, payments — and it lands here."
                        : "Nothing matches “\(query)”.")
            } else {
                List {
                    ForEach(filtered) { session in
                        Button {
                            selected = SelectedVisit(id: session.id)
                        } label: {
                            WebTrailRow(session: session)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .contentShape(Rectangle())
                        .listRowBackground(BugeyeTheme.background)
                        .listRowSeparatorTint(BugeyeTheme.surfaceRaised)
                    }
                }
                .listStyle(.plain)
                .modifier(KeyboardDismissOnScroll())
            }
        }
        .bugeyeScreen(title: "WebView history")
        .alert("Clear WebView history?", isPresented: $confirmingClear) {
            Button("Clear", role: .destructive) { store.clear() }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Discards all \(store.sessions.count) sessions and deletes the file they are persisted in.")
        }
        .fullScreenCover(item: $selected) { selection in
            CoverNavigation(
                onBack: { selected = nil },
                content: {
                    WebVisitDetailView(sessionId: selection.id)
                })
        }
    }
}

private struct KeyboardDismissOnScroll: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 16, *) {
            content.scrollDismissesKeyboard(.immediately)
        } else {
            content
        }
    }
}

struct WebTrailRow: View {
    let session: WebVisit

    private static let timeFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "HH:mm:ss"
        return formatter
    }()

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            HStack(spacing: 6) {
                Text(session.displayTitle)
                    .font(.bugeye(.footnote, .semibold))
                    .foregroundColor(BugeyeTheme.textPrimary)
                    .lineLimit(1)
                if session.authToken != nil {
                    badge("token", BugeyeTheme.accent)
                }
            }
            Text(session.currentURL)
                .font(.caption.monospaced())
                .foregroundColor(BugeyeTheme.textSecondary)
                .lineLimit(2)
            Text(
                "\(Self.timeFormatter.string(from: session.startedAt))  ·  \(counted(session.localStorage.count, "storage write"))  ·  \(counted(session.pageLoads, "page load"))"
            )
            .font(.bugeye(.caption2))
            .foregroundColor(BugeyeTheme.textSecondary)
        }
        .padding(.vertical, 2)
    }

    private func badge(_ text: String, _ color: Color) -> some View {
        Text(text)
            .font(.bugeye(.caption2, .bold))
            .foregroundColor(color)
            .padding(.horizontal, 4)
            .overlay(RoundedRectangle(cornerRadius: 3).stroke(color.opacity(0.6)))
    }
}

struct WebVisitDetailView: View {
    let sessionId: UUID
    @ObservedObject private var store = WebTrail.shared
    @State private var toast: String?

    private var session: WebVisit? {
        store.sessions.first { $0.id == sessionId }
    }

    private static let dateFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return formatter
    }()

    private static let timeFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "HH:mm:ss.SSS"
        return formatter
    }()

    var body: some View {
        Group {
            if let session {
                content(session)
            } else {
                EmptyState(
                    systemImage: "safari", title: "Session no longer available",
                    message: "It aged out of the last \(WebTrail.maxSessions), or was cleared.")
            }
        }
        .bugeyeScreen(title: "WebView")
        .bugeyeToast($toast)
    }

    private func content(_ session: WebVisit) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(session.displayTitle)
                        .font(.bugeye(.headline))
                        .foregroundColor(BugeyeTheme.textPrimary)
                    Text(Self.dateFormatter.string(from: session.startedAt))
                        .font(.bugeye(.caption))
                        .foregroundColor(BugeyeTheme.textSecondary)
                    HStack(spacing: 16) {
                        copyButton(
                            "Copy JSON", value: Self.json(session), toastText: "Session JSON copied — secrets masked")
                        copyButton(
                            "Copy unmasked", value: Self.json(session, masked: false),
                            toastText: "Session JSON copied — contains live credentials")
                    }
                }

                urlSection(session)
                tokenSection(session)

                if !session.localStorage.isEmpty {
                    SectionTitle("Local storage (\(session.localStorage.count))")
                    ForEach(Array(session.localStorage.enumerated()), id: \.offset) { _, write in
                        storageRow(write)
                    }
                }
                if let line = Self.emptySectionsLine(session) { note(line) }

                SectionTitle("Navigation trail (\(counted(session.pageLoads, "page load")))")
                if session.navigations.isEmpty {
                    note("The page never reported a navigation.")
                } else {
                    ForEach(Array(session.navigationsForDisplay().enumerated()), id: \.offset) { _, step in
                        navigationRow(step)
                    }
                }
            }
            .padding(16)
        }
    }

    @ViewBuilder
    private func urlSection(_ session: WebVisit) -> some View {
        sectionHeader("Loaded URL", copy: Redactor.maskURL(session.requestedURL))
        monospaced(session.requestedURL)
        if session.currentURL != session.requestedURL {
            note("Now at:")
            monospaced(session.currentURL)
        }
        let params = QueryParams.parameters(in: session.requestedURL)
        if !params.isEmpty {
            SectionTitle("Query params (\(params.count))")
            KeyValueList(pairs: params)
        }
    }

    @ViewBuilder
    private func tokenSection(_ session: WebVisit) -> some View {
        if let token = session.authToken {
            SectionTitle("Auth token")
            note("Passed by the host when the page was opened.")
            monospaced(token)
        }
    }

    /// One calm line for the sections that have nothing to show.
    static func emptySectionsLine(_ session: WebVisit) -> String? {
        var empty: [String] = []
        if QueryParams.parameters(in: session.requestedURL).isEmpty { empty.append("query params") }
        if session.authToken == nil { empty.append("auth token") }
        if session.localStorage.isEmpty { empty.append("local storage") }
        guard let last = empty.last else { return nil }
        let list = empty.count == 1 ? last : empty.dropLast().joined(separator: ", ") + " or " + last
        return "No \(list)."
    }

    private func storageRow(_ write: WebVisit.StorageWrite) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                Text(write.operation == .clear ? "localStorage.clear()" : (write.key ?? "?"))
                    .font(.caption.weight(.semibold).monospaced())
                    .foregroundColor(write.operation == .set ? BugeyeTheme.accent : BugeyeTheme.warning)
                if write.operation == .remove {
                    Text("removed")
                        .font(.bugeye(.caption2))
                        .foregroundColor(BugeyeTheme.warning)
                }
                Spacer()
                Text(Self.timeFormatter.string(from: write.timestamp))
                    .font(.bugeye(.caption2))
                    .foregroundColor(BugeyeTheme.textSecondary)
                if let value = write.value {
                    copyButton(
                        "Copy", value: Redactor.maskStorageValue(value, forKey: write.key) ?? value,
                        toastText: "Value copied — secrets masked")
                }
            }
            if let value = write.value {
                Text(JsonColorizer.highlighted(JsonColorizer.prettyPrinted(String(value.prefix(8_192)))))
                    .font(.caption2.monospaced())
                    .textSelection(.enabled)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .padding(10)
        .background(BugeyeTheme.surface)
        .cornerRadius(8)
    }

    private func navigationRow(_ step: WebVisit.Navigation) -> some View {
        HStack(alignment: .top, spacing: 8) {
            Text(Self.label(step.phase))
                .font(.bugeye(.caption2, .bold))
                .foregroundColor(Self.color(step.phase))
                .frame(width: 84, alignment: .leading)
            VStack(alignment: .leading, spacing: 1) {
                Text(step.url)
                    .font(.caption2.monospaced())
                    .foregroundColor(BugeyeTheme.textPrimary)
                    .textSelection(.enabled)
                Text(Self.timeFormatter.string(from: step.timestamp))
                    .font(.bugeye(.caption2))
                    .foregroundColor(BugeyeTheme.textSecondary)
            }
        }
    }

    private func sectionHeader(_ title: String, copy value: String) -> some View {
        HStack {
            SectionTitle(title)
            Spacer()
            copyButton("Copy", value: value, toastText: "\(title) copied")
        }
    }

    private func copyButton(_ label: String, value: String, toastText: String) -> some View {
        Button {
            UIPasteboard.general.string = value
            withAnimation { toast = toastText }
        } label: {
            Label(label, systemImage: "doc.on.doc")
                .font(.bugeye(.caption2, .semibold))
                .foregroundColor(BugeyeTheme.accent)
        }
    }

    private func monospaced(_ text: String) -> some View {
        Text(text)
            .font(.caption.monospaced())
            .foregroundColor(BugeyeTheme.textPrimary)
            .textSelection(.enabled)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(10)
            .background(BugeyeTheme.surface)
            .cornerRadius(8)
    }

    private func note(_ text: String) -> some View {
        Text(text)
            .font(.bugeye(.caption))
            .foregroundColor(BugeyeTheme.textSecondary)
    }

    private static func label(_ phase: NavigationPhase) -> String {
        switch phase {
        case .started: return "started"
        case .openedExternally: return "to Safari"
        case .committed: return "committed"
        case .finished: return "finished"
        case .redirected: return "redirected"
        case .blocked: return "blocked"
        case .historyUpdated: return "history updated"
        }
    }

    private static func color(_ phase: NavigationPhase) -> Color {
        switch phase {
        case .started: return BugeyeTheme.textSecondary
        case .openedExternally: return BugeyeTheme.error
        case .committed: return Color.indigo
        case .finished: return BugeyeTheme.success
        case .redirected: return BugeyeTheme.textSecondary
        case .blocked: return BugeyeTheme.error
        case .historyUpdated: return BugeyeTheme.textSecondary
        }
    }

    /// Later writes to the same key overwrite earlier ones; values are masked by default.
    static func json(_ session: WebVisit, masked: Bool = true) -> String {
        var storage: [String: String] = [:]
        for write in session.localStorage {
            switch write.operation {
            case .set:
                if let key = write.key {
                    let value = write.value ?? ""
                    storage[key] = masked ? Redactor.maskStorageValue(value, forKey: key) : value
                }
            case .remove: if let key = write.key { storage[key] = nil }
            case .clear: storage.removeAll()
            }
        }
        func url(_ value: String) -> String { masked ? Redactor.maskURL(value) : value }
        let object: [String: Any] = [
            "title": session.title ?? NSNull(),
            "when": dateFormatter.string(from: session.startedAt),
            "requestedUrl": url(session.requestedURL),
            "currentUrl": url(session.currentURL),
            "authToken": session.authToken.map { masked ? Redactor.mask : $0 } ?? NSNull(),
            "localStorage": storage,
            "navigations": session.navigations.map {
                "\(timeFormatter.string(from: $0.timestamp)) \(label($0.phase)) \(url($0.url))"
            }
        ]
        guard
            let data = try? JSONSerialization.data(
                withJSONObject: object,
                options: [.prettyPrinted, .sortedKeys, .withoutEscapingSlashes])
        else { return "" }
        return String(data: data, encoding: .utf8) ?? ""
    }
}
