import SwiftUI

enum JsonColorizer {
    static func prettyPrinted(_ raw: String) -> String {
        prettyPrintedIfJSON(raw) ?? raw
    }

    /// nil when `raw` is not a JSON object or array. Slashes are left unescaped, so URLs in a
    /// response read as `https://…` rather than `https:\/\/…`.
    static func prettyPrintedIfJSON(_ raw: String) -> String? {
        guard let data = raw.data(using: .utf8),
              let object = try? JSONSerialization.jsonObject(with: data, options: [.fragmentsAllowed]),
              JSONSerialization.isValidJSONObject(object),
              let prettyData = try? JSONSerialization.data(withJSONObject: object,
                                                            options: [.prettyPrinted, .sortedKeys, .withoutEscapingSlashes]),
              let pretty = String(data: prettyData, encoding: .utf8) else { return nil }
        return pretty
    }

    static func highlighted(_ text: String) -> AttributedString {
        var result = AttributedString()
        var plainRunStart = text.startIndex
        var index = text.startIndex

        func flushPlain(upTo end: String.Index) {
            guard plainRunStart < end else { return }
            var piece = AttributedString(String(text[plainRunStart..<end]))
            piece.foregroundColor = BugeyeTheme.textPrimary
            result += piece
        }

        func append(_ range: Range<String.Index>, color: Color) {
            flushPlain(upTo: range.lowerBound)
            var piece = AttributedString(String(text[range]))
            piece.foregroundColor = color
            result += piece
            plainRunStart = range.upperBound
        }

        while index < text.endIndex {
            let character = text[index]
            if character == "\"" {
                if let closing = closingQuote(in: text, after: index) {
                    let stringRange = index..<text.index(after: closing)
                    let isKey = nextNonWhitespace(in: text, after: stringRange.upperBound) == ":"
                    append(stringRange, color: isKey ? BugeyeTheme.accent : .green)
                    index = stringRange.upperBound
                    continue
                }
            } else if character.isNumber || (character == "-" && isDigitAfter(text, index)) {
                let end = numberEnd(in: text, from: index)
                append(index..<end, color: .orange)
                index = end
                continue
            } else if let keywordEnd = keywordEnd(in: text, from: index) {
                append(index..<keywordEnd, color: .purple)
                index = keywordEnd
                continue
            }
            index = text.index(after: index)
        }
        flushPlain(upTo: text.endIndex)
        return result
    }

    private static func closingQuote(in text: String, after opening: String.Index) -> String.Index? {
        var index = text.index(after: opening)
        var escaped = false
        while index < text.endIndex {
            let character = text[index]
            if escaped {
                escaped = false
            } else if character == "\\" {
                escaped = true
            } else if character == "\"" {
                return index
            }
            index = text.index(after: index)
        }
        return nil
    }

    private static func nextNonWhitespace(in text: String, after start: String.Index) -> Character? {
        var index = start
        while index < text.endIndex {
            let character = text[index]
            if !character.isWhitespace { return character }
            index = text.index(after: index)
        }
        return nil
    }

    private static func isDigitAfter(_ text: String, _ index: String.Index) -> Bool {
        let next = text.index(after: index)
        return next < text.endIndex && text[next].isNumber
    }

    private static func numberEnd(in text: String, from start: String.Index) -> String.Index {
        var index = text.index(after: start)
        while index < text.endIndex, "0123456789.eE+-".contains(text[index]) {
            index = text.index(after: index)
        }
        return index
    }

    private static func keywordEnd(in text: String, from start: String.Index) -> String.Index? {
        for keyword in ["true", "false", "null"] where text[start...].hasPrefix(keyword) {
            return text.index(start, offsetBy: keyword.count)
        }
        return nil
    }
}
