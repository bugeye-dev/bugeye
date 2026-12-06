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
            SearchField(text: $query, placeholder: "Search URL, title or storage").padding(.horizontal, Space.gutter)
            ReadOnlyNotice(reason: store.readOnlyReason).padding(.horizontal, Space.gutter).padding(.top, Space.s8)
            if filtered.isEmpty {
                EmptyState(
                    systemImage: "macwindow", title: query.isEmpty ? "No WebViews opened yet" : "No matches",
                    message: query.isEmpty
                        ? "Open any web screen — reschedule, referral, onboarding, payments — and it lands here."
                        : "Nothing matches “\(query)”.")
            } else {
                ScrollView {
                    ListCard {
                        DividedRows(data: filtered, inset: 60) { session in
                            Button {
                                selected = SelectedVisit(id: session.id)
                            } label: {
                                WebTrailRow(session: session).contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, Space.gutter).padding(.vertical, Space.s12)
                }
                .dismissesKeyboardOnScroll()
            }
        }
        .bugeyeScreen(
            title: "WebView history",
            subtitle: "\(filtered.count) of \(store.sessions.count) · last \(WebTrail.maxSessions)"
        ) {
            BugeyeButton(title: "Clear", symbol: "trash", kind: .ghost, small: true) { confirmingClear = true }
                .disabled(store.sessions.isEmpty)
        }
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

struct WebTrailRow: View {
    let session: WebVisit

    private static let timeFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "HH:mm:ss"
        return formatter
    }()

    var body: some View {
        HStack(spacing: Space.s12) {
            IconTile(symbol: "macwindow", tone: .blue, radius: Radius.tile)
            VStack(alignment: .leading, spacing: Space.s2) {
                Text(session.displayTitle).font(.bugeye(.bodyStrong)).foregroundColor(BugeyeTheme.textPrimary)
                    .lineLimit(1)
                Text(
                    "\(Self.timeFormatter.string(from: session.startedAt)) · \(counted(session.localStorage.count, "write")) · \(counted(session.pageLoads, "load"))"
                )
                .font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary).monospacedDigit().lineLimit(1)
            }
            Spacer(minLength: 0)
            if session.authToken != nil { Tag(text: "token", kind: .accent) }
        }
        .padding(.horizontal, Space.s12).padding(.vertical, Space.s10).frame(minHeight: 58)
        .accessibilityElement(children: .combine)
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
                    .bugeyeScreen(
                        title: session.displayTitle, subtitle: Self.dateFormatter.string(from: session.startedAt)
                    ) {
                        menu(session)
                    }
            } else {
                EmptyState(
                    systemImage: "macwindow", title: "Session no longer available",
                    message: "It aged out of the last \(WebTrail.maxSessions), or was cleared."
                )
                .bugeyeScreen(title: "WebView")
            }
        }
        .bugeyeToast($toast)
    }

    private func menu(_ session: WebVisit) -> some View {
        Menu {
            Button {
                copy(Self.json(session), "Session JSON copied — secrets masked")
            } label: {
                Label("Copy JSON", systemImage: "doc.on.doc")
            }
            Button {
                copy(Self.json(session, masked: false), "Session JSON copied — contains live credentials")
            } label: {
                Label("Copy JSON, unmasked", systemImage: "exclamationmark.triangle")
            }
        } label: {
            Image(systemName: "square.and.arrow.up").font(.system(size: 18, weight: .semibold))
                .foregroundColor(BugeyeTheme.textPrimary).frame(width: Space.touch, height: Space.touch)
        }
        .accessibilityLabel("Copy session")
    }

    private func copy(_ value: String, _ text: String) {
        UIPasteboard.general.string = value
        toast = text
    }

    private func content(_ session: WebVisit) -> some View {
        ScreenScroll {
            urlSection(session)
            tokenSection(session)

            if !session.localStorage.isEmpty {
                SectionHeader(title: "Local storage") { Text("\(session.localStorage.count)").monospacedDigit() }
                ForEach(Array(session.localStorage.enumerated()), id: \.offset) { _, write in
                    storageRow(write)
                }
            }
            if let line = Self.emptySectionsLine(session) { note(line) }

            SectionHeader(title: "Navigation trail") { Text(counted(session.pageLoads, "page load")) }
            if session.navigations.isEmpty {
                note("The page never reported a navigation.")
            } else {
                ListCard {
                    DividedRows(
                        data: Array(session.navigationsForDisplay().enumerated()).map {
                            Step(id: $0.offset, step: $0.element)
                        }, inset: 0
                    ) {
                        navigationRow($0.step)
                    }
                }
            }
        }
    }

    private struct Step: Identifiable {
        let id: Int
        let step: WebVisit.Navigation
    }

    @ViewBuilder
    private func urlSection(_ session: WebVisit) -> some View {
        SectionHeader(title: "Loaded URL") {
            BugeyeButton(title: "Copy", symbol: "doc.on.doc", kind: .ghost, small: true) {
                copy(Redactor.maskURL(session.requestedURL), "Loaded URL copied")
            }
        }
        CodeBlock(text: AttributedString(session.requestedURL))
        if session.currentURL != session.requestedURL {
            note("Now at:")
            CodeBlock(text: AttributedString(session.currentURL))
        }
        let params = QueryParams.parameters(in: session.requestedURL)
        if !params.isEmpty {
            SectionHeader(title: "Query params") { Text("\(params.count)").monospacedDigit() }
            KeyValueList(pairs: params)
        }
    }

    @ViewBuilder
    private func tokenSection(_ session: WebVisit) -> some View {
        if let token = session.authToken {
            SectionHeader(title: "Auth token")
            note("Passed by the host when the page was opened.")
            CodeBlock(text: AttributedString(token))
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
        VStack(alignment: .leading, spacing: Space.s8) {
            HStack {
                VStack(alignment: .leading, spacing: Space.s2) {
                    Text(write.operation == .clear ? "localStorage.clear()" : (write.key ?? "?"))
                        .font(.bugeye(.mono, .semibold))
                        .foregroundColor(write.operation == .set ? BugeyeTheme.textPrimary : BugeyeTheme.warningText)
                    Text(
                        (write.operation == .remove ? "removed · " : "")
                            + Self.timeFormatter.string(from: write.timestamp)
                    )
                    .font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary).monospacedDigit()
                }
                Spacer()
                if let value = write.value {
                    BugeyeButton(title: "Copy", symbol: "doc.on.doc", kind: .ghost, small: true) {
                        copy(
                            Redactor.maskStorageValue(value, forKey: write.key) ?? value,
                            "Value copied — secrets masked")
                    }
                }
            }
            if let value = write.value {
                CodeBlock(text: JsonColorizer.highlighted(JsonColorizer.prettyPrinted(String(value.prefix(8_192)))))
            }
        }
        .bugeyeCard()
    }

    private func navigationRow(_ step: WebVisit.Navigation) -> some View {
        VStack(alignment: .leading, spacing: Space.s2) {
            Text(step.url).font(.bugeye(.mono)).foregroundColor(BugeyeTheme.textPrimary).textSelection(.enabled)
            Text("\(Self.label(step.phase)) · \(Self.timeFormatter.string(from: step.timestamp))")
                .font(.bugeye(.supporting)).foregroundColor(Self.color(step.phase)).monospacedDigit()
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, Space.s16).padding(.vertical, Space.s10)
    }

    private func note(_ text: String) -> some View {
        Text(text).font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary)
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
        case .openedExternally: return BugeyeTheme.dangerText
        case .committed: return BugeyeTheme.Tone.violet.ink
        case .finished: return BugeyeTheme.successText
        case .redirected: return BugeyeTheme.textSecondary
        case .blocked: return BugeyeTheme.dangerText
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
