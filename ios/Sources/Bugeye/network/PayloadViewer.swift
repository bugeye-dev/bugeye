import SwiftUI
import UniformTypeIdentifiers

struct PayloadViewer: View {
    let title: String
    let state: PayloadState
    var contentType: String?
    @ObservedObject var copier: Copier

    @State private var raw: String = ""
    @State private var pretty: String = ""
    @State private var isJSON = false
    @State private var showRaw = false
    // One Text with tens of thousands of characters fails to lay out, so split it into chunks.
    @State private var blocks: [AttributedString] = []
    @State private var visibleChunks = 1
    @State private var find = ""
    @State private var isPreparing = true

    /// Small bodies are formatted at once, so they never flash a spinner.
    init(title: String, state: PayloadState, contentType: String? = nil, copier: Copier) {
        self.title = title
        self.state = state
        self.contentType = contentType
        self.copier = copier
        if case .captured(let text, _) = state, text.utf8.count <= Self.instantBytes {
            let formatted = JsonColorizer.prettyPrintedIfJSON(text)
            let prettyText = formatted ?? text
            _raw = State(initialValue: text)
            _pretty = State(initialValue: prettyText)
            _isJSON = State(initialValue: formatted != nil)
            _blocks = State(initialValue: [JsonColorizer.highlighted(Self.chunk(0, of: prettyText))])
            _isPreparing = State(initialValue: false)
        }
    }

    private var shown: String { showRaw ? raw : pretty }

    private static let instantBytes = 16_384

    private static let chunkSize = 8_192

    var body: some View {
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
            if isJSON { formatChoice }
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
                    Redactor.maskBody(shown.isEmpty ? (state.capturedText ?? "") : shown, contentType: contentType),
                    as: "body")
            }
        }
    }

    private var formatChoice: some View {
        Pills(
            items: [.init(value: false, title: "Formatted"), .init(value: true, title: "Raw")],
            selection: Binding(get: { showRaw }, set: { if $0 != showRaw { toggleRaw() } }), fill: false)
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
            Text("Binary, \(bytes) bytes").font(.bugeye(.body)).foregroundColor(BugeyeTheme.textSecondary)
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
        VStack(alignment: .leading, spacing: 6) {
            findField
            Group {
                if isPreparing {
                    ProgressView().tint(BugeyeTheme.accentText)
                        .frame(maxWidth: .infinity)
                        .padding()
                } else if find.isEmpty {
                    // A Text pinned to maxWidth .infinity inside a horizontal ScrollView never lays out.
                    LazyVStack(alignment: .leading, spacing: 0) {
                        ForEach(blocks.indices, id: \.self) { index in
                            Text(blocks[index])
                                .font(.bugeye(.mono))
                                .textSelection(.enabled)
                                .fixedSize(horizontal: false, vertical: true)
                                .frame(maxWidth: .infinity, alignment: .leading)
                        }
                    }
                    if shown.count > visibleChunks * Self.chunkSize {
                        Button(action: { showMore() }) {
                            Text(
                                "Show more (\(HttpExchange.formatBytes(shown.count - visibleChunks * Self.chunkSize)) remaining)"
                            )
                            .font(.bugeye(.supportingStrong))
                            .foregroundColor(BugeyeTheme.accentText)
                        }
                        .padding(.top, 6)
                    }
                } else {
                    matchesView
                }
            }
        }
        .padding(Space.s12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(BugeyeTheme.subtle, in: RoundedRectangle(cornerRadius: Radius.sm, style: .continuous))
        .onAppear { prepare(text: text) }
    }

    private var findField: some View {
        HStack(spacing: Space.s6) {
            Image(systemName: "text.magnifyingglass").font(.bugeye(.supporting))
                .foregroundColor(BugeyeTheme.textTertiary)
            TextField("", text: $find)
                .placeholder(shown: find.isEmpty, text: "Find in body")
                .font(.bugeye(.supporting))
                .foregroundColor(BugeyeTheme.textPrimary)
                .tint(BugeyeTheme.accentText)
                .autocapitalization(.none)
                .disableAutocorrection(true)
            if !find.isEmpty {
                Button(action: { find = "" }) {
                    Image(systemName: "xmark.circle.fill").font(.bugeye(.supporting))
                        .foregroundColor(BugeyeTheme.textTertiary)
                }
                .accessibilityLabel("Clear")
            }
        }
        .padding(Space.s8)
        .background(BugeyeTheme.subtle, in: RoundedRectangle(cornerRadius: Radius.sm, style: .continuous))
    }

    private var matchingLines: [String] {
        shown
            .components(separatedBy: "\n")
            .filter { $0.range(of: find, options: .caseInsensitive) != nil }
    }

    private var matchesView: some View {
        let lines = matchingLines
        return VStack(alignment: .leading, spacing: 4) {
            Text(counted(lines.count, "matching line"))
                .font(.bugeye(.supporting))
                .foregroundColor(BugeyeTheme.textSecondary)
            Text(lines.prefix(300).joined(separator: "\n"))
                .font(.bugeye(.mono))
                .foregroundColor(BugeyeTheme.textPrimary)
                .textSelection(.enabled)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private func showMore() {
        let source = shown
        let nextChunk = visibleChunks
        visibleChunks += 1
        DispatchQueue.global(qos: .userInitiated).async {
            let block = JsonColorizer.highlighted(Self.chunk(nextChunk, of: source))
            DispatchQueue.main.async { self.blocks.append(block) }
        }
    }

    private func prepare(text: String) {
        guard isPreparing else { return }
        DispatchQueue.global(qos: .userInitiated).async {
            let formatted = JsonColorizer.prettyPrintedIfJSON(text)
            let prettyText = formatted ?? text
            let firstBlock = JsonColorizer.highlighted(Self.chunk(0, of: prettyText))
            DispatchQueue.main.async {
                self.raw = text
                self.pretty = prettyText
                self.isJSON = formatted != nil
                self.blocks = [firstBlock]
                self.isPreparing = false
            }
        }
    }

    private func toggleRaw() {
        showRaw.toggle()
        visibleChunks = 1
        let source = shown
        DispatchQueue.global(qos: .userInitiated).async {
            let firstBlock = JsonColorizer.highlighted(Self.chunk(0, of: source))
            DispatchQueue.main.async { self.blocks = [firstBlock] }
        }
    }

    private static func chunk(_ index: Int, of source: String) -> String {
        let start = index * chunkSize
        guard start < source.count else { return "" }
        let lower = source.index(source.startIndex, offsetBy: start)
        let upper = source.index(lower, offsetBy: chunkSize, limitedBy: source.endIndex) ?? source.endIndex
        return String(source[lower..<upper])
    }
}
