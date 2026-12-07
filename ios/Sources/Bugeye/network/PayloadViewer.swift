import SwiftUI
import UniformTypeIdentifiers

struct PayloadViewer: View {
    let title: String
    let state: PayloadState
    var contentType: String?
    /// Names this body in the formatted-document cache, so switching tabs never formats it twice.
    var cacheKey: String?
    /// The screen's scroll view, so Find can bring the current match into view.
    var scroller: ScrollViewProxy?
    @ObservedObject var copier: Copier

    @StateObject private var find: BodyFind
    @State private var loaded: JsonDocument?
    @State private var slow = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    /// `find` opens with that text already searched.
    init(
        title: String, state: PayloadState, contentType: String? = nil, cacheKey: String? = nil,
        scroller: ScrollViewProxy? = nil, find query: String = "", copier: Copier
    ) {
        self.title = title
        self.state = state
        self.contentType = contentType
        self.cacheKey = cacheKey
        self.scroller = scroller
        self.copier = copier
        _find = StateObject(wrappedValue: BodyFind(query: query))
    }

    private var document: JsonDocument? {
        guard let text = state.capturedText else { return nil }
        if let loaded, loaded.isFor(text) { return loaded }
        return JsonDocument.ready(text, key: cacheKey)
    }

    /// The find field is a section header, so it stays pinned while the body scrolls under it.
    var body: some View {
        Section {
            card
        } header: {
            if state.capturedText != nil {
                FindBar(find: find)
                    .padding(.vertical, Space.s8)
                    .background(BugeyeTheme.canvas.padding(.horizontal, -Space.gutter))
            }
        }
    }

    private var card: some View {
        VStack(alignment: .leading, spacing: Space.s12) {
            // At the largest text sizes the title takes its own line and the size and Copy go below it.
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .firstTextBaseline) {
                    titleText
                    sizeText
                    Spacer()
                    copyButton
                }
                VStack(alignment: .leading, spacing: Space.s8) {
                    titleText.fixedSize(horizontal: false, vertical: true)
                    HStack(alignment: .center) {
                        sizeText
                        Spacer()
                        copyButton
                    }
                }
            }
            contentView
        }
        .bugeyeCard()
    }

    private var titleText: some View {
        Text(title).font(.bugeye(.titleLarge)).foregroundColor(BugeyeTheme.textPrimary)
    }

    @ViewBuilder
    private var sizeText: some View {
        if case .captured(_, let bytes) = state {
            Text(HttpExchange.formatBytes(bytes)).font(.bugeye(.supporting))
                .foregroundColor(BugeyeTheme.textSecondary).monospacedDigit()
        }
    }

    @ViewBuilder
    private var copyButton: some View {
        if state.capturedText != nil {
            CopyButton(copied: copier.isCopied("body")) {
                copier.copy(
                    Redactor.maskBody(document?.copyText ?? state.capturedText ?? "", contentType: contentType),
                    as: "body")
            }
        }
    }

    @ViewBuilder
    private var contentView: some View {
        switch state {
        case .absent:
            placeholderText("No body")
        case .tooLarge(let bytes):
            placeholderText(
                "Body too large to display (\(HttpExchange.formatBytes(bytes))). The first 1 MiB was streamed to the app untouched; only display is capped."
            )
        case .notReadable(let reason):
            placeholderText("Body not captured: \(reason)")
        case .captured(let text, _):
            capturedView(text: text)
        case .binary(let bytes, _, _):
            binaryView(bytes: bytes)
        }
    }

    private func binaryView(bytes: Int) -> some View {
        VStack(alignment: .leading, spacing: Space.s12) {
            Text(state.notKeptNote ?? "Binary, \(bytes) bytes").font(.bugeye(.body)).foregroundColor(
                BugeyeTheme.textSecondary)
            if let data = state.binaryData {
                BugeyeButton(
                    title: "Share bytes (not masked)", symbol: "square.and.arrow.up", kind: .outline, small: true,
                    identifier: "bugeye.payload.shareBinary"
                ) { shareRaw(data) }
            }
        }
    }

    private func shareRaw(_ data: Data) {
        let ext =
            contentType?.split(separator: ";").first
            .flatMap { UTType(mimeType: $0.trimmingCharacters(in: .whitespaces))?.preferredFilenameExtension } ?? "bin"
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("body.\(ext)")
        do {
            try data.write(to: url, options: .atomic)
            OverlayPresenter.shared.share(fileURL: url)
        } catch {
            return
        }
    }

    private func placeholderText(_ message: String) -> some View {
        Text(message)
            .font(.bugeye(.body))
            .foregroundColor(BugeyeTheme.textSecondary)
    }

    private func capturedView(text: String) -> some View {
        let document = document
        return VStack(alignment: .leading, spacing: Space.s8) {
            if let note = document?.note { JsonNote(text: note) }
            Group {
                if let document {
                    JsonRows(
                        document: document, matches: find.isActive ? find.matches : nil,
                        current: find.isActive ? find.current : nil)
                } else {
                    JsonLoading(slow: slow)
                }
            }
            .modifier(JsonWell(enabled: true))
            // Return and the step buttons keep the keyboard up; tapping the body puts it away.
            .simultaneousGesture(TapGesture().onEnded { UIApplication.shared.dismissKeyboard() })
        }
        .onAppear { if let document { find.attach(document) } }
        .onChange(of: text) { _ in if let document { find.attach(document) } }
        .task(id: text) {
            guard document == nil else { return }
            slow = false
            let timer = Task { @MainActor in
                try? await Task.sleep(nanoseconds: JsonLoading.delay)
                if !Task.isCancelled { slow = true }
            }
            let ready = await JsonDocument.load(text, key: cacheKey)
            timer.cancel()
            loaded = ready
            slow = false
            find.attach(ready)
        }
        .onChange(of: find.scrollRequest) { _ in scrollToCurrent() }
    }

    /// Brings the current match's row about a third of the way down the screen.
    private func scrollToCurrent() {
        guard let scroller, let document, let range = find.currentRange else { return }
        let row = document.row(containing: range.lowerBound)
        withAnimation(reduceMotion ? nil : Motion.easeInOut()) {
            scroller.scrollTo(JsonRowID(row: row), anchor: UnitPoint(x: 0.5, y: 1.0 / 3))
        }
    }
}
