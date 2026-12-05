import SwiftUI
import UIKit

enum CodeText {
    enum Token: Equatable {
        case key
        case string
        case number
        case keyword
    }

    /// Above this many UTF-16 units live colouring is skipped, so typing in a huge body stays smooth.
    static let highlightLimit = 20_000
    static let maxMatches = 500
    static let indentUnit = "  "

    /// JSON token ranges, in one pass over UTF-16 (NSRange-native, so they apply straight to the
    /// text view's storage). Not a validator: anything that isn't a token is left uncoloured.
    static func tokens(in text: NSString) -> [(range: NSRange, token: Token)] {
        var result: [(range: NSRange, token: Token)] = []
        let length = text.length
        var index = 0
        while index < length {
            let unit = text.character(at: index)
            if unit == quote {
                let end = closingQuote(in: text, after: index)
                guard let end else {
                    result.append((NSRange(location: index, length: length - index), .string))
                    break
                }
                var next = end + 1
                while next < length, isWhitespace(text.character(at: next)) { next += 1 }
                let isKey = next < length && text.character(at: next) == colon
                result.append((NSRange(location: index, length: end - index + 1), isKey ? .key : .string))
                index = end + 1
                continue
            }
            if isDigit(unit) || (unit == minus && index + 1 < length && isDigit(text.character(at: index + 1))) {
                var end = index + 1
                while end < length, isNumberPart(text.character(at: end)) { end += 1 }
                result.append((NSRange(location: index, length: end - index), .number))
                index = end
                continue
            }
            if let keywordLength = keyword(in: text, at: index) {
                result.append((NSRange(location: index, length: keywordLength), .keyword))
                index += keywordLength
                continue
            }
            index += 1
        }
        return result
    }

    /// Case-insensitive, non-overlapping, capped at 500 matches.
    static func matches(of needle: String, in text: NSString, limit: Int = maxMatches) -> [NSRange] {
        let trimmed = needle.trimmingCharacters(in: .whitespaces)
        guard !trimmed.isEmpty else { return [] }
        var ranges: [NSRange] = []
        var location = 0
        while ranges.count < limit, location < text.length {
            let found = text.range(of: trimmed, options: .caseInsensitive,
                                   range: NSRange(location: location, length: text.length - location))
            guard found.location != NSNotFound else { break }
            ranges.append(found)
            location = found.location + max(found.length, 1)
        }
        return ranges
    }

    /// What Return should insert at `range`, and where the caret goes (an offset from
    /// `range.location`): keep the line's indent; after `{` or `[` indent one more level; between
    /// `{}` / `[]` open them onto three lines with the caret on the middle one.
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

    // MARK: - UTF-16 helpers

    private static let quote: unichar = 0x22
    private static let backslash: unichar = 0x5C
    private static let colon: unichar = 0x3A
    private static let minus: unichar = 0x2D
    private static let closingBrace: unichar = 0x7D
    private static let closingBracket: unichar = 0x5D

    private static func closingQuote(in text: NSString, after opening: Int) -> Int? {
        var index = opening + 1
        var escaped = false
        while index < text.length {
            let unit = text.character(at: index)
            if escaped {
                escaped = false
            } else if unit == backslash {
                escaped = true
            } else if unit == quote {
                return index
            }
            index += 1
        }
        return nil
    }

    private static func keyword(in text: NSString, at index: Int) -> Int? {
        for word in ["true", "false", "null"] {
            let length = word.utf16.count
            guard index + length <= text.length,
                  text.substring(with: NSRange(location: index, length: length)) == word else { continue }
            return length
        }
        return nil
    }

    private static func isDigit(_ unit: unichar) -> Bool { unit >= 0x30 && unit <= 0x39 }
    private static func isWhitespace(_ unit: unichar) -> Bool { unit == 0x20 || unit == 0x0A || unit == 0x0D || unit == 0x09 }
    private static func isNumberPart(_ unit: unichar) -> Bool {
        isDigit(unit) || unit == 0x2E || unit == 0x65 || unit == 0x45 || unit == 0x2B || unit == minus
    }
}

/// An editable, monospaced, JSON-coloured text view with search-hit highlighting.
struct CodeEditor: UIViewRepresentable {
    @Binding var text: String
    var matches: [NSRange] = []
    /// Index into `matches` to select and scroll to.
    var activeMatch: Int?

    static let font = UIFont.monospacedSystemFont(ofSize: 13, weight: .regular)

    func makeCoordinator() -> Coordinator { Coordinator(parent: self) }

    func makeUIView(context: Context) -> UITextView {
        let view = UITextView()
        view.backgroundColor = UIColor(BugeyeTheme.editorSurface)
        view.font = Self.font
        view.textColor = .white
        view.tintColor = .systemCyan
        view.keyboardAppearance = .dark
        // A JSON editor: no smart quotes/dashes, no autocorrect, no auto-capitals.
        view.autocorrectionType = .no
        view.autocapitalizationType = .none
        view.spellCheckingType = .no
        view.smartQuotesType = .no
        view.smartDashesType = .no
        view.smartInsertDeleteType = .no
        view.alwaysBounceVertical = true
        view.textContainerInset = UIEdgeInsets(top: 10, left: 6, bottom: 10, right: 6)
        view.accessibilityIdentifier = "bugeye.codeEditor"
        view.delegate = context.coordinator
        view.text = text
        context.coordinator.restyle(view)
        return view
    }

    func updateUIView(_ view: UITextView, context: Context) {
        let coordinator = context.coordinator
        coordinator.parent = self
        if view.text != text {
            view.text = text
            coordinator.restyle(view)
        } else if coordinator.appliedMatches != matches {
            coordinator.restyle(view)
        }
        if let activeMatch, matches.indices.contains(activeMatch), coordinator.selectedRange != matches[activeMatch] {
            let range = matches[activeMatch]
            coordinator.selectedRange = range
            view.selectedRange = range
            view.scrollRangeToVisible(range)
        }
    }

    final class Coordinator: NSObject, UITextViewDelegate {
        var parent: CodeEditor
        var appliedMatches: [NSRange] = []
        var selectedRange: NSRange?

        init(parent: CodeEditor) {
            self.parent = parent
        }

        func textViewDidChange(_ textView: UITextView) {
            parent.text = textView.text
            restyle(textView)
        }

        func textView(_ textView: UITextView, shouldChangeTextIn range: NSRange, replacementText text: String) -> Bool {
            guard text == "\n" else { return true }
            let newline = CodeText.newline(in: textView.text as NSString, replacing: range)
            // A bare newline needs nothing special — and replacing it ourselves would call back here.
            guard newline.insertion != "\n",
                  let start = textView.position(from: textView.beginningOfDocument, offset: range.location),
                  let end = textView.position(from: start, offset: range.length),
                  let textRange = textView.textRange(from: start, to: end) else { return true }
            textView.replace(textRange, withText: newline.insertion)   // undoable, and fires textViewDidChange
            textView.selectedRange = NSRange(location: range.location + newline.caret, length: 0)
            return false
        }

        /// Recolours in place: attributes only, the text and selection are untouched.
        func restyle(_ textView: UITextView) {
            let storage = textView.textStorage
            let base: [NSAttributedString.Key: Any] = [.font: CodeEditor.font, .foregroundColor: UIColor.white]
            storage.beginEditing()
            storage.setAttributes(base, range: NSRange(location: 0, length: storage.length))
            if storage.length <= CodeText.highlightLimit {
                for (range, token) in CodeText.tokens(in: storage.string as NSString) {
                    storage.addAttribute(.foregroundColor, value: Self.color(token), range: range)
                }
            }
            for range in parent.matches where NSMaxRange(range) <= storage.length {
                storage.addAttribute(.backgroundColor, value: UIColor.systemYellow.withAlphaComponent(0.35), range: range)
            }
            storage.endEditing()
            textView.typingAttributes = base
            appliedMatches = parent.matches
        }

        /// JSON token colours.
        private static func color(_ token: CodeText.Token) -> UIColor {
            switch token {
            case .key: return UIColor(red: 0.54, green: 0.77, blue: 1.0, alpha: 1)
            case .string: return UIColor(red: 0.61, green: 0.89, blue: 0.66, alpha: 1)
            case .number: return UIColor(red: 0.91, green: 0.77, blue: 0.41, alpha: 1)
            case .keyword: return UIColor(red: 0.83, green: 0.55, blue: 1.0, alpha: 1)
            }
        }
    }
}

/// Full-screen editor for a mock's response body.
struct PayloadEditorView: View {
    @Binding var text: String
    let onDone: () -> Void
    @State private var query = ""
    @State private var activeIndex: Int?

    var body: some View {
        let matches = CodeText.matches(of: query, in: text as NSString)
        let isBlank = text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        let formatted = isBlank ? nil : JsonColorizer.prettyPrintedIfJSON(text)
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 12) {
                Text("Response body")
                    .font(.headline)
                    .foregroundColor(BugeyeTheme.textPrimary)
                Spacer()
                if !isBlank {
                    Text(formatted == nil ? "Not JSON" : "Valid JSON")
                        .font(.caption2.weight(.bold))
                        .foregroundColor(formatted == nil ? BugeyeTheme.error : BugeyeTheme.success)
                    // Only for parseable JSON, so it never silently does nothing.
                    Button("Format") { if let formatted { text = formatted } }
                        .disabled(formatted == nil)
                        .foregroundColor(formatted == nil ? BugeyeTheme.textSecondary : BugeyeTheme.accent)
                }
                Button("Done", action: onDone)
                    .font(.body.weight(.semibold))
                    .foregroundColor(BugeyeTheme.accent)
            }
            searchBar(matches)
            CodeEditor(text: $text, matches: matches, activeMatch: activeIndex)
                .cornerRadius(10)
        }
        .padding(16)
        .background(BugeyeTheme.background.ignoresSafeArea())
        .preferredColorScheme(.dark)
        .onChange(of: query) { _ in activeIndex = CodeText.matches(of: query, in: text as NSString).isEmpty ? nil : 0 }
    }

    private func searchBar(_ matches: [NSRange]) -> some View {
        HStack(spacing: 8) {
            Image(systemName: "text.magnifyingglass")
                .foregroundColor(BugeyeTheme.textSecondary)
            TextField("", text: $query)
                .placeholder(shown: query.isEmpty, text: "Find in response body")
                .font(.footnote)
                .foregroundColor(BugeyeTheme.textPrimary)
                .tint(BugeyeTheme.accent)
                .autocapitalization(.none)
                .disableAutocorrection(true)
            if !query.isEmpty {
                Text(counter(matches))
                    .font(.caption.monospacedDigit())
                    .foregroundColor(matches.isEmpty ? BugeyeTheme.warning : BugeyeTheme.textSecondary)
                Button { step(-1, matches.count) } label: { Image(systemName: "chevron.up") }
                    .disabled(matches.isEmpty)
                Button { step(1, matches.count) } label: { Image(systemName: "chevron.down") }
                    .disabled(matches.isEmpty)
            }
        }
        .foregroundColor(BugeyeTheme.accent)
        .padding(8)
        .background(BugeyeTheme.surface)
        .cornerRadius(8)
    }

    private func counter(_ matches: [NSRange]) -> String {
        guard !matches.isEmpty else { return "No matches" }
        let position = (activeIndex ?? 0) + 1
        let total = matches.count >= CodeText.maxMatches ? "\(CodeText.maxMatches)+" : "\(matches.count)"
        return "\(position) of \(total)"
    }

    private func step(_ delta: Int, _ count: Int) {
        guard count > 0 else { return }
        activeIndex = ((activeIndex ?? 0) + delta + count) % count
    }
}
