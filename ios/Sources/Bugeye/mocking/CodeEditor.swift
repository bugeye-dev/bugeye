import SwiftUI
import UIKit

enum CodeText {
    static let indentUnit = "  "

    static func newline(in text: NSString, replacing range: NSRange) -> (insertion: String, caret: Int) {
        let lineStart = text.lineRange(for: NSRange(location: range.location, length: 0)).location
        let beforeCaret = text.substring(with: NSRange(location: lineStart, length: range.location - lineStart))
        let indent = String(beforeCaret.prefix { $0 == " " || $0 == "\t" })
        let opener = beforeCaret.trimmingCharacters(in: .whitespaces).last
        let afterIndex = range.location + range.length
        let closer = afterIndex < text.length ? text.character(at: afterIndex) : 0
        guard opener == "{" || opener == "[" else {
            return ("\n" + indent, 1 + indent.utf16.count)
        }
        let inner = indent + indentUnit
        if closer == closingBrace || closer == closingBracket {
            return ("\n" + inner + "\n" + indent, 1 + inner.utf16.count)
        }
        return ("\n" + inner, 1 + inner.utf16.count)
    }

    /// A pasted JSON object or array, formatted to sit at the indent of the line it lands on.
    static func formattedPaste(_ pasted: String, in text: NSString, at location: Int) -> String? {
        guard pasted.utf16.count > 1, JsonFormatter.looksLikeJSON(pasted) else { return nil }
        let lineStart = text.lineRange(for: NSRange(location: location, length: 0)).location
        let before = text.substring(with: NSRange(location: lineStart, length: location - lineStart))
        let indent = String(before.prefix { $0 == " " })
        return JsonFormatter.formattedText(pasted.trimmingCharacters(in: .whitespacesAndNewlines), indent: indent)
    }

    private static let closingBrace: unichar = 0x7D
    private static let closingBracket: unichar = 0x5D
}

/// Colours and hanging indents for editable JSON, a few lines at a time, so typing never waits on the whole text.
enum CodeStyle {
    /// Colour runs in `text`, as UTF-16 ranges for the text view.
    static func tokens(in text: String) -> [(range: NSRange, token: JsonToken)] {
        let bytes = Array(text.utf8)
        let units = utf16Offsets(bytes)
        var spans: [JsonSpan] = []
        bytes.withUnsafeBufferPointer { buffer in
            var start = 0
            while start <= buffer.count {
                var end = start
                while end < buffer.count, buffer[end] != JsonFormatter.newline { end += 1 }
                JsonTokenizer.scanLine(buffer, from: start, to: end, offset: 0, into: &spans)
                start = end + 1
            }
        }
        return spans.map {
            let from = Int(units[Int($0.start)])
            return (NSRange(location: from, length: Int(units[Int($0.end)]) - from), $0.token)
        }
    }

    /// Restyles every line that touches `range`.
    static func restyle(_ storage: NSTextStorage, around range: NSRange, metrics: JsonMetrics) {
        let string = storage.string as NSString
        let clamped = NSRange(location: min(range.location, string.length), length: 0)
        let lines = string.lineRange(
            for: NSRange(
                location: clamped.location,
                length: min(range.length, string.length - clamped.location)))
        guard lines.length > 0 else { return }
        let text = string.substring(with: lines)
        let nsText = text as NSString
        var byIndent: [Int: [NSAttributedString.Key: Any]] = [:]
        let colors = Dictionary(
            uniqueKeysWithValues: JsonToken.allCases.map { ($0, UIColor(JsonMetrics.color($0, json: true))) })
        storage.beginEditing()
        var lineStart = 0
        repeat {
            let line = nsText.lineRange(for: NSRange(location: lineStart, length: 0))
            var spaces = 0
            while spaces < line.length, nsText.character(at: line.location + spaces) == space { spaces += 1 }
            let attributes = byIndent[spaces] ?? attributes(indent: spaces, metrics: metrics)
            byIndent[spaces] = attributes
            storage.setAttributes(
                attributes, range: NSRange(location: lines.location + line.location, length: line.length))
            lineStart = NSMaxRange(line)
        } while lineStart < nsText.length
        for (run, token) in tokens(in: text) {
            storage.addAttribute(
                .foregroundColor, value: colors[token] as Any,
                range: NSRange(location: lines.location + run.location, length: run.length))
        }
        storage.endEditing()
    }

    private static let space: unichar = 0x20

    /// The font, punctuation colour and a paragraph that wraps back to its own indent.
    static func attributes(indent spaces: Int, metrics: JsonMetrics) -> [NSAttributedString.Key: Any] {
        [
            .font: metrics.uiFont, .foregroundColor: UIColor(BugeyeTheme.codePunctuation),
            .paragraphStyle: paragraph(indent: min(spaces, maxIndent), metrics: metrics)
        ]
    }

    /// Deeper indents than this stop pushing wrapped lines right, so text keeps some room.
    private static let maxIndent = 24

    private static func paragraph(indent spaces: Int, metrics: JsonMetrics) -> NSParagraphStyle {
        let style = NSMutableParagraphStyle()
        style.lineSpacing = metrics.lineSpacing
        style.headIndent = CGFloat(spaces) * metrics.advance
        return style
    }

    /// `result[i]` is the UTF-16 offset of UTF-8 offset `i`.
    static func utf16Offsets(_ bytes: [UInt8]) -> [Int32] {
        var result = [Int32](repeating: 0, count: bytes.count + 1)
        bytes.withUnsafeBufferPointer { buffer in
            var units: Int32 = 0
            for index in 0..<buffer.count {
                result[index] = units
                let byte = buffer[index]
                if byte & 0xC0 != 0x80 { units += byte >= 0xF0 ? 2 : 1 }
            }
            result[buffer.count] = units
        }
        return result
    }
}

/// The mock body editor: JetBrains Mono, live colours, hanging indents and indent guides, on TextKit 2.
struct CodeEditor: UIViewRepresentable {
    @Binding var text: String
    /// Find matches as UTF-16 ranges, and the current one.
    var matches: [NSRange] = []
    var current: Int?
    /// Bumped when the current match should scroll into view.
    var scrollRequest = 0

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeCoordinator() -> Coordinator {
        Coordinator(parent: self, metrics: .at(UIFontMetrics(forTextStyle: .footnote).scaledValue(for: 13)))
    }

    func makeUIView(context: Context) -> UITextView {
        let view = UITextView(usingTextLayoutManager: true)
        let coordinator = context.coordinator
        view.backgroundColor = UIColor(BugeyeTheme.subtle)
        view.tintColor = UIColor(BugeyeTheme.accentText)
        view.autocorrectionType = .no
        view.autocapitalizationType = .none
        view.spellCheckingType = .no
        view.smartQuotesType = .no
        view.smartDashesType = .no
        view.smartInsertDeleteType = .no
        view.alwaysBounceVertical = true
        view.textContainerInset = UIEdgeInsets(top: 12, left: 12, bottom: 12, right: 12)
        view.textContainer.lineFragmentPadding = 0
        view.accessibilityIdentifier = "bugeye.codeEditor"
        view.delegate = coordinator
        view.textStorage.delegate = coordinator
        view.textLayoutManager?.delegate = coordinator
        view.text = text
        coordinator.restyleAll(view)
        return view
    }

    func updateUIView(_ view: UITextView, context: Context) {
        let coordinator = context.coordinator
        coordinator.parent = self
        if view.text != text {
            view.text = text
            coordinator.restyleAll(view)
        } else if coordinator.applied.matches != matches || coordinator.applied.current != current {
            coordinator.highlight(view)
        }
        if coordinator.applied.scrollRequest != scrollRequest {
            coordinator.applied.scrollRequest = scrollRequest
            if let current, matches.indices.contains(current) {
                coordinator.scroll(view, to: matches[current], animated: !reduceMotion)
            }
        }
    }

    final class Coordinator: NSObject, UITextViewDelegate, NSTextStorageDelegate, NSTextLayoutManagerDelegate {
        var parent: CodeEditor
        let metrics: JsonMetrics
        var applied: (matches: [NSRange], current: Int?, scrollRequest: Int) = ([], nil, 0)
        private var edited: NSRange?

        init(parent: CodeEditor, metrics: JsonMetrics) {
            self.parent = parent
            self.metrics = metrics
        }

        // MARK: Typing

        func textStorage(
            _ textStorage: NSTextStorage, didProcessEditing editedMask: NSTextStorage.EditActions,
            range editedRange: NSRange, changeInLength delta: Int
        ) {
            guard editedMask.contains(.editedCharacters) else { return }
            edited = edited.map { NSUnionRange($0, editedRange) } ?? editedRange
        }

        func textViewDidChange(_ textView: UITextView) {
            if let range = edited, NSMaxRange(range) <= textView.textStorage.length {
                CodeStyle.restyle(textView.textStorage, around: range, metrics: metrics)
            }
            edited = nil
            textView.typingAttributes = CodeStyle.attributes(indent: currentIndent(textView), metrics: metrics)
            parent.text = textView.text
        }

        func textView(_ textView: UITextView, shouldChangeTextIn range: NSRange, replacementText text: String) -> Bool {
            let current = textView.text as NSString
            if text == "\n" {
                let newline = CodeText.newline(in: current, replacing: range)
                // A bare newline needs nothing, and replacing it ourselves would call back here.
                guard newline.insertion != "\n" else { return true }
                replace(textView, range: range, with: newline.insertion)
                textView.selectedRange = NSRange(location: range.location + newline.caret, length: 0)
                return false
            }
            guard let formatted = CodeText.formattedPaste(text, in: current, at: range.location), formatted != text
            else { return true }
            // Swapping text in while paste is still running confuses the layout and the caret, so wait for it.
            DispatchQueue.main.async { [weak self] in
                guard NSMaxRange(range) <= textView.textStorage.length else { return }
                self?.replace(textView, range: range, with: formatted)
                let caret = NSRange(location: range.location + formatted.utf16.count, length: 0)
                textView.selectedRange = caret
                textView.scrollRangeToVisible(caret)
            }
            return false
        }

        private func replace(_ textView: UITextView, range: NSRange, with text: String) {
            guard let start = textView.position(from: textView.beginningOfDocument, offset: range.location),
                let end = textView.position(from: start, offset: range.length),
                let textRange = textView.textRange(from: start, to: end)
            else { return }
            let before = textView.textStorage.length
            textView.replace(textRange, withText: text)
            // Smart Punctuation can still curl quotes here despite smartQuotesType = .no; put back what we meant.
            let length = textView.textStorage.length - before + range.length
            let inserted = NSRange(location: range.location, length: length)
            guard NSMaxRange(inserted) <= textView.textStorage.length,
                (textView.text as NSString).substring(with: inserted) != text
            else { return }
            textView.textStorage.replaceCharacters(in: inserted, with: text)
            parent.text = textView.text
        }

        private func currentIndent(_ textView: UITextView) -> Int {
            let string = textView.text as NSString
            let location = min(textView.selectedRange.location, string.length)
            let line = string.lineRange(for: NSRange(location: location, length: 0))
            return string.substring(with: line).prefix { $0 == " " }.count
        }

        // MARK: Styling

        func restyleAll(_ textView: UITextView) {
            let storage = textView.textStorage
            CodeStyle.restyle(storage, around: NSRange(location: 0, length: storage.length), metrics: metrics)
            if storage.length == 0 { textView.typingAttributes = CodeStyle.attributes(indent: 0, metrics: metrics) }
            applied.matches = []
            highlight(textView)
        }

        /// Every match gets the subtle accent and the current one a stronger fill.
        func highlight(_ textView: UITextView) {
            let storage = textView.textStorage
            storage.beginEditing()
            storage.removeAttribute(.backgroundColor, range: NSRange(location: 0, length: storage.length))
            let subtle = UIColor(BugeyeTheme.accentSubtle)
            let strong = UIColor(BugeyeTheme.accent.opacity(0.35))
            for (index, range) in parent.matches.enumerated() where NSMaxRange(range) <= storage.length {
                storage.addAttribute(.backgroundColor, value: index == parent.current ? strong : subtle, range: range)
            }
            storage.endEditing()
            applied.matches = parent.matches
            applied.current = parent.current
        }

        /// Puts `range` about a third of the way down the editor.
        func scroll(_ textView: UITextView, to range: NSRange, animated: Bool) {
            guard NSMaxRange(range) <= textView.textStorage.length,
                let start = textView.position(from: textView.beginningOfDocument, offset: range.location),
                let end = textView.position(from: start, offset: range.length),
                let textRange = textView.textRange(from: start, to: end)
            else { return }
            let rect = textView.firstRect(for: textRange)
            guard !rect.isNull, !rect.isInfinite else { return }
            let inset = textView.adjustedContentInset
            let maxY = max(-inset.top, textView.contentSize.height + inset.bottom - textView.bounds.height)
            let y = min(max(rect.minY - textView.bounds.height / 3, -inset.top), maxY)
            textView.setContentOffset(CGPoint(x: textView.contentOffset.x, y: y), animated: animated)
        }

        // MARK: Guides

        func textLayoutManager(
            _ textLayoutManager: NSTextLayoutManager, textLayoutFragmentFor location: NSTextLocation,
            in textElement: NSTextElement
        ) -> NSTextLayoutFragment {
            let spaces = (textElement as? NSTextParagraph)?.attributedString.string.prefix { $0 == " " }.count ?? 0
            guard spaces >= 2 else {
                return NSTextLayoutFragment(textElement: textElement, range: textElement.elementRange)
            }
            let fragment = GuideFragment(textElement: textElement, range: textElement.elementRange)
            fragment.levels = spaces / 2
            fragment.indent = metrics.indent
            fragment.advance = metrics.advance
            return fragment
        }
    }
}

/// A paragraph that draws one faint hairline per indent level behind its text.
final class GuideFragment: NSTextLayoutFragment {
    var levels = 0
    var indent: CGFloat = 0
    var advance: CGFloat = 0

    override func draw(at point: CGPoint, in context: CGContext) {
        let width = 1 / max(UITraitCollection.current.displayScale, 1)
        let color = UIColor(BugeyeTheme.borderStrong).resolvedColor(with: .current).withAlphaComponent(0.5)
        context.saveGState()
        context.setFillColor(color.cgColor)
        for level in 0..<levels {
            let x = point.x + CGFloat(level) * indent + (advance - width) / 2
            context.fill(CGRect(x: x, y: point.y, width: width, height: layoutFragmentFrame.height))
        }
        context.restoreGState()
        super.draw(at: point, in: context)
    }
}

struct PayloadEditorView: View {
    @Binding var text: String
    let onDone: () -> Void
    @StateObject private var find = BodyFind()
    @StateObject private var check = BodyCheck()

    var body: some View {
        VStack(alignment: .leading, spacing: Space.s12) {
            FindBar(find: find, placeholder: "Find in response body")
            CodeEditor(
                text: $text, matches: find.isActive ? check.ranges(find.matches) : [],
                current: find.isActive ? find.current : nil, scrollRequest: find.scrollRequest
            )
            .clipShape(RoundedRectangle(cornerRadius: Radius.sm, style: .continuous))
            if let status = check.status {
                Text(status)
                    .font(.bugeye(.supporting))
                    .foregroundColor(status.hasPrefix("Error") ? BugeyeTheme.dangerText : BugeyeTheme.textSecondary)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityIdentifier("bugeye.editor.status")
            }
        }
        .padding(.horizontal, Space.gutter).padding(.bottom, Space.s16)
        .bugeyeScreen(title: "Response body", back: false) {
            BugeyeButton(title: "Done", small: true, action: onDone)
        }
        .onAppear {
            if let formatted = JsonFormatter.formattedText(text), formatted != text { text = formatted }
            check.run(text, find: find, delay: 0)
        }
        .onChange(of: text) { check.run($0, find: find) }
    }
}

/// The editor's quiet status line and its find text, refreshed off the main thread a moment after typing stops.
@MainActor
final class BodyCheck: ObservableObject {
    @Published private(set) var status: String?
    private var document: JsonDocument?
    private var pending: Task<Void, Never>?
    private var converted: (matches: JsonMatches, ranges: [NSRange])?

    static let debounce: UInt64 = 150_000_000

    func run(_ text: String, find: BodyFind, delay: UInt64 = debounce) {
        pending?.cancel()
        if delay == 0, text.utf8.count <= JsonDocument.instantBytes {
            apply(Self.status(of: text), JsonDocument.plain(text), find: find)
            return
        }
        pending = Task { [weak self] in
            if delay > 0 { try? await Task.sleep(nanoseconds: delay) }
            guard !Task.isCancelled else { return }
            let result = await Task.detached(priority: .userInitiated) {
                (Self.status(of: text), JsonDocument.plain(text))
            }.value
            guard !Task.isCancelled else { return }
            self?.apply(result.0, result.1, find: find)
        }
    }

    /// Find's byte ranges as UTF-16 ranges for the text view.
    func ranges(_ matches: JsonMatches) -> [NSRange] {
        if let converted, converted.matches == matches { return converted.ranges }
        guard let document else { return [] }
        let units = CodeStyle.utf16Offsets(document.bytes)
        let ranges = matches.ranges.map {
            NSRange(location: Int(units[$0.lowerBound]), length: Int(units[$0.upperBound] - units[$0.lowerBound]))
        }
        converted = (matches, ranges)
        return ranges
    }

    private func apply(_ status: String?, _ document: JsonDocument, find: BodyFind) {
        self.status = status
        self.document = document
        converted = nil
        find.attach(document, keepingPlace: true)
    }

    nonisolated static func status(of text: String) -> String? {
        guard !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return nil }
        guard JsonFormatter.looksLikeJSON(text) else { return "Not JSON" }
        return JsonFormatter.validate(text)?.description ?? "Valid JSON"
    }
}
