import SwiftUI
import UniformTypeIdentifiers

struct PayloadViewer: View {
    let title: String
    let state: PayloadState
    var contentType: String?
    /// Names this body in the formatted-document cache, so switching tabs never formats it twice.
    var cacheKey: String?
    @ObservedObject var copier: Copier

    @State private var loaded: JsonDocument?
    @State private var slow = false
    @State private var find = ""

    private var document: JsonDocument? {
        guard let text = state.capturedText else { return nil }
        if let loaded, loaded.isFor(text) { return loaded }
        return JsonDocument.ready(text, key: cacheKey)
    }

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
        let document = document
        return VStack(alignment: .leading, spacing: Space.s8) {
            findField
            if let note = document?.note { JsonNote(text: note) }
            Group {
                if let document {
                    if find.isEmpty {
                        JsonRows(document: document)
                    } else {
                        matchesView(document)
                    }
                } else {
                    JsonLoading(slow: slow)
                }
            }
            .modifier(JsonWell(enabled: true))
        }
        .task(id: text) {
            guard document == nil else { return }
            slow = false
            let timer = Task { @MainActor in
                try? await Task.sleep(nanoseconds: JsonLoading.delay)
                if !Task.isCancelled { slow = true }
            }
            loaded = await JsonDocument.load(text, key: cacheKey)
            timer.cancel()
            slow = false
        }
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

    private func matchesView(_ document: JsonDocument) -> some View {
        let lines = document.copyText.components(separatedBy: "\n")
            .filter { $0.range(of: find, options: .caseInsensitive) != nil }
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
}
