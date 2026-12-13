import Foundation

/// For text the app wrote, such as crash messages: the body rule, then `name=value` pairs and bearer tokens.
enum BridgeFreeText {
    private static let pair = try? NSRegularExpression(
        pattern: #"([A-Za-z0-9_.\-]+)(\s*[=:]\s*)("[^"]*"|'[^']*'|[^\s,;&)}\]"'=]+)"#)
    private static let bearer = try? NSRegularExpression(
        pattern: #"(?i)\b(bearer|basic)(\s+)[A-Za-z0-9._~+/=\-]{8,}"#)

    static func mask(_ text: String) -> String {
        var result = Redactor.maskBody(text)
        if let bearer {
            result = replace(bearer, in: result) { groups in groups[1] + groups[2] + Redactor.mask }
        }
        return maskPairs(result)
    }

    /// A pair that is not secret only moves the scan past its separator, so `failed: token=abc` still finds `token=`.
    private static func maskPairs(_ text: String) -> String {
        guard let pair else { return text }
        let ns = text as NSString
        var output = ""
        var cursor = 0
        var from = 0
        while from < ns.length,
            let match = pair.firstMatch(in: text, range: NSRange(location: from, length: ns.length - from))
        {
            let name = ns.substring(with: match.range(at: 1))
            if Redactor.isSensitiveName(name) {
                let separatorEnd = match.range(at: 2).location + match.range(at: 2).length
                output += ns.substring(with: NSRange(location: cursor, length: separatorEnd - cursor)) + Redactor.mask
                cursor = match.range.location + match.range.length
                from = cursor
            } else {
                from = match.range(at: 2).location + match.range(at: 2).length
            }
        }
        return output + ns.substring(from: cursor)
    }

    private static func replace(
        _ regex: NSRegularExpression, in text: String, with build: ([String]) -> String
    ) -> String {
        let whole = NSRange(text.startIndex..., in: text)
        var output = ""
        var cursor = text.startIndex
        for match in regex.matches(in: text, range: whole) {
            guard let range = Range(match.range, in: text) else { continue }
            output += text[cursor..<range.lowerBound]
            let groups = (0..<match.numberOfRanges).map { index in
                Range(match.range(at: index), in: text).map { String(text[$0]) } ?? ""
            }
            output += build(groups)
            cursor = range.upperBound
        }
        return output + text[cursor...]
    }
}
