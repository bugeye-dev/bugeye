import SwiftUI
import UniformTypeIdentifiers

struct PayloadViewer: View {
    let title: String
    let state: PayloadState
    /// The body's Content-Type, so a form body is masked pair by pair when copied.
    var contentType: String?
    let onCopy: (String, String) -> Void

    @State private var raw: String = ""
    @State private var pretty: String = ""
    @State private var isJSON = false
    /// JSON opens formatted; "Raw" shows the bytes exactly as they went over the wire.
    @State private var showRaw = false
    /// Rendered in per-chunk blocks: one SwiftUI Text holding tens of thousands of characters
    /// silently fails to lay out, so each block stays small and the list grows on demand.
    @State private var blocks: [AttributedString] = []
    @State private var visibleChunks = 1
    @State private var find = ""
    @State private var isPreparing = true

    /// The text currently on screen; Copy and Find both work on exactly this.
    private var shown: String { showRaw ? raw : pretty }

    private static let chunkSize = 8_192

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text(title.uppercased())
                    .font(.caption2.weight(.semibold))
                    .foregroundColor(BugeyeTheme.textSecondary)
                if case .captured(_, let bytes) = state {
                    Text(HttpExchange.formatBytes(bytes))
                        .font(.caption2)
                        .foregroundColor(BugeyeTheme.textSecondary)
                }
                Spacer()
                if isJSON {
                    Button(showRaw ? "Format JSON" : "Raw") { toggleRaw() }
                        .font(.caption2.weight(.semibold))
                        .foregroundColor(BugeyeTheme.accent)
                        .padding(.trailing, 8)
                }
                if state.capturedText != nil {
                    Button(action: { onCopy(Redactor.maskBody(shown.isEmpty ? (state.capturedText ?? "") : shown, contentType: contentType),
                                  "Body copied — secrets masked") }) {
                        Label("Copy", systemImage: "doc.on.doc")
                            .font(.caption2.weight(.semibold))
                            .foregroundColor(BugeyeTheme.accent)
                    }
                }
            }
            contentView
        }
    }

    @ViewBuilder
    private var contentView: some View {
        switch state {
        case .absent:
            placeholderText("No body")
        case .tooLarge(let bytes):
            placeholderText("Body too large to display (\(HttpExchange.formatBytes(bytes))). The first 1 MiB was streamed to the app untouched; only display is capped.")
        case .notReadable(let reason):
            placeholderText("Body not captured: \(reason)")
        case .captured(let text, _):
            capturedView(text: text)
        case .binary(let bytes, _, _):
            binaryView(bytes: bytes)
        }
    }

    /// "Binary, N bytes" and, when the bytes were kept, a share action for the raw data.
    private func binaryView(bytes: Int) -> some View {
        HStack {
            Text("Binary, \(bytes) bytes")
                .font(.footnote)
                .foregroundColor(BugeyeTheme.textSecondary)
            Spacer()
            if let data = state.binaryData {
                Button(action: { shareRaw(data) }) {
                    Label("Share bytes (not masked)", systemImage: "square.and.arrow.up")
                        .font(.caption2.weight(.semibold))
                        .foregroundColor(BugeyeTheme.accent)
                }
                .accessibilityIdentifier("bugeye.payload.shareBinary")
            }
        }
        .padding(10)
        .background(BugeyeTheme.surface)
        .cornerRadius(8)
    }

    /// Writes the bytes to a temporary file, named for the content type, and opens the share sheet.
    private func shareRaw(_ data: Data) {
        let ext = contentType?.split(separator: ";").first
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
            .font(.footnote)
            .foregroundColor(BugeyeTheme.textSecondary)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(10)
            .background(BugeyeTheme.surface)
            .cornerRadius(8)
    }

    private func capturedView(text: String) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            findField
            Group {
                if isPreparing {
                    ProgressView().tint(BugeyeTheme.accent)
                        .frame(maxWidth: .infinity)
                        .padding()
                } else if find.isEmpty {
                    // Text wraps rather than scrolling horizontally: a Text pinned to
                    // maxWidth .infinity inside a horizontal ScrollView never lays out.
                    LazyVStack(alignment: .leading, spacing: 0) {
                        ForEach(blocks.indices, id: \.self) { index in
                            Text(blocks[index])
                                .font(.caption.monospaced())
                                .textSelection(.enabled)
                                .fixedSize(horizontal: false, vertical: true)
                                .frame(maxWidth: .infinity, alignment: .leading)
                        }
                    }
                    if shown.count > visibleChunks * Self.chunkSize {
                        Button(action: { showMore() }) {
                            Text("Show more (\(HttpExchange.formatBytes(shown.count - visibleChunks * Self.chunkSize)) remaining)")
                                .font(.caption.weight(.semibold))
                                .foregroundColor(BugeyeTheme.accent)
                        }
                        .padding(.top, 6)
                    }
                } else {
                    matchesView
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(10)
        .background(BugeyeTheme.surface)
        .cornerRadius(8)
        .onAppear { prepare(text: text) }
    }

    private var findField: some View {
        HStack(spacing: 6) {
            Image(systemName: "text.magnifyingglass")
                .font(.caption)
                .foregroundColor(BugeyeTheme.textSecondary)
            TextField("", text: $find)
                .placeholder(shown: find.isEmpty, text: "Find in body")
                .font(.caption)
                .foregroundColor(BugeyeTheme.textPrimary)
                .tint(BugeyeTheme.accent)
                .autocapitalization(.none)
                .disableAutocorrection(true)
            if !find.isEmpty {
                Button(action: { find = "" }) {
                    Image(systemName: "xmark.circle.fill")
                        .font(.caption)
                        .foregroundColor(BugeyeTheme.textSecondary)
                }
            }
        }
        .padding(6)
        .background(BugeyeTheme.surfaceRaised)
        .cornerRadius(6)
    }

    private var matchingLines: [String] {
        shown
            .components(separatedBy: "\n")
            .filter { $0.range(of: find, options: .caseInsensitive) != nil }
    }

    private var matchesView: some View {
        let lines = matchingLines
        return VStack(alignment: .leading, spacing: 4) {
            Text("\(lines.count) matching line\(lines.count == 1 ? "" : "s")")
                .font(.caption2)
                .foregroundColor(BugeyeTheme.textSecondary)
            Text(lines.prefix(300).joined(separator: "\n"))
                .font(.caption.monospaced())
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

    /// Character slice `index` of `source`, sized to `chunkSize`.
    private static func chunk(_ index: Int, of source: String) -> String {
        let start = index * chunkSize
        guard start < source.count else { return "" }
        let lower = source.index(source.startIndex, offsetBy: start)
        let upper = source.index(lower, offsetBy: chunkSize, limitedBy: source.endIndex) ?? source.endIndex
        return String(source[lower..<upper])
    }
}

/// Minimal JSON pretty-printer + token colouriser. Not a validator — anything that fails to
/// parse as JSON is shown verbatim in the default text colour.
