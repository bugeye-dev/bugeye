import Foundation

/// For text the app wrote, such as crash messages. The same rule as Android, with vectors in
/// `spec/fixtures/redaction/free-text.json`: the body rule, URLs, `Bearer` and `Basic` credentials, then every
/// `name=value` or `name: value` whose name is sensitive, masking the value up to the next space, `&`, `;`, `,`
/// or quote. An `=` inside the value belongs to it.
enum BridgeFreeText {
    private static let url = try? NSRegularExpression(pattern: #"https?://[^\s"'<>]+"#)
    private static let bearer = try? NSRegularExpression(pattern: #"(?i)\b(bearer)(\s+)[A-Za-z0-9._~+/=\-]+"#)
    private static let basic = try? NSRegularExpression(pattern: #"\b(Basic)(\s+)[A-Za-z0-9+/=]{8,}"#)
    private static let pair = try? NSRegularExpression(pattern: #"([A-Za-z0-9_.\-]+)(\s*[=:]\s*)"#)
    private static let stops: Set<unichar> = Set("&;,\"'".utf16)

    /// A crash with its text, stack and details masked.
    static func masked(_ entry: CrashEntry) -> CrashEntry {
        CrashEntry(
            id: entry.id, kind: entry.kind, type: entry.type, message: entry.message.map(mask),
            stackTrace: entry.stackTrace.map(mask), threadName: entry.threadName, timestamp: entry.timestamp,
            details: entry.details.reduce(into: [:]) { result, pair in
                result[pair.key] = Redactor.isSensitiveName(pair.key) ? Redactor.mask : mask(pair.value)
            })
    }

    static func mask(_ text: String) -> String {
        var result = Redactor.maskBody(text)
        if let url { result = replace(url, in: result) { Redactor.maskURL($0[0]) } }
        if let bearer { result = replace(bearer, in: result) { $0[1] + $0[2] + Redactor.mask } }
        if let basic { result = replace(basic, in: result) { $0[1] + $0[2] + Redactor.mask } }
        return maskPairs(result)
    }

    /// A name that is not sensitive only moves the scan past its separator, so `failed: token=abc` still finds `token=`.
    private static func maskPairs(_ text: String) -> String {
        guard let pair else { return text }
        let ns = text as NSString
        var output = ""
        var at = 0
        while at < ns.length,
            let match = pair.firstMatch(in: text, range: NSRange(location: at, length: ns.length - at))
        {
            let start = match.range.location + match.range.length
            output += ns.substring(with: NSRange(location: at, length: start - at))
            at = start
            guard Redactor.isSensitiveName(ns.substring(with: match.range(at: 1))) else { continue }
            let end = valueEnd(ns, from: start)
            if end == start { continue }
            let first = ns.character(at: start)
            if first == 0x22 || first == 0x27 {
                output += ns.substring(with: NSRange(location: start, length: 1)) + Redactor.mask
                if end > start + 1, ns.character(at: end - 1) == first {
                    output += ns.substring(with: NSRange(location: start, length: 1))
                }
            } else {
                output += Redactor.mask
            }
            at = end
        }
        return output + ns.substring(from: at)
    }

    private static func valueEnd(_ text: NSString, from start: Int) -> Int {
        guard start < text.length else { return start }
        let first = text.character(at: start)
        if first == 0x22 || first == 0x27 {
            var index = start + 1
            while index < text.length {
                if text.character(at: index) == first { return index + 1 }
                index += 1
            }
            return text.length
        }
        var end = start
        while end < text.length {
            let unit = text.character(at: end)
            if stops.contains(unit) || isSpace(unit) { break }
            end += 1
        }
        return end
    }

    private static func isSpace(_ unit: unichar) -> Bool {
        Unicode.Scalar(unit).map { CharacterSet.whitespacesAndNewlines.contains($0) } ?? false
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
