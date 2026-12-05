import Foundation

/// The single place that decides what counts as a secret, and how it is hidden.
///
/// Every function is pure. One name rule serves header names, query and fragment parameters,
/// JSON keys, form keys and localStorage keys. The Android build implements the same rule and
/// both are checked against the shared vectors in `spec/fixtures/redaction`.
enum Redactor {
    static let mask = "••••"

    /// Words that look like `auth` but are not secrets. Dropped before matching.
    private static let exceptionWords: Set<String> = ["author", "authors", "authored", "authority"]
    /// Words that mark a name as sensitive only when they stand alone (`cardPin`, but not `sidebar`).
    private static let exactWords: Set<String> = ["otp", "pin", "cvv", "pwd", "ssn", "sid", "jwt"]
    /// Fragments that mark a name as sensitive wherever they occur in the joined words.
    private static let fragments = [
        "token", "password", "passwd", "secret", "apikey", "auth", "session", "sessid", "cookie", "credential",
        "signature", "privatekey"
    ]

    // MARK: - Names

    /// Lowercased words of `name`: split on every non-alphanumeric character and on
    /// lower-to-upper camelCase boundaries (`cardPin` -> `card`, `pin`).
    static func words(of name: String) -> [String] {
        var result: [String] = []
        var current = ""
        var previous: Character?
        for character in name {
            guard character.isLetter || character.isNumber else {
                if !current.isEmpty { result.append(current) }
                current = ""
                previous = nil
                continue
            }
            if let previous, previous.isLowercase, character.isUppercase {
                result.append(current)
                current = ""
            }
            current.append(character)
            previous = character
        }
        if !current.isEmpty { result.append(current) }
        return result.map { $0.lowercased() }
    }

    static func isSensitiveName(_ name: String) -> Bool {
        let kept = words(of: name).filter { !exceptionWords.contains($0) }
        if kept.contains(where: exactWords.contains) { return true }
        let joined = kept.joined()
        return fragments.contains { joined.contains($0) }
    }

    /// Same headers, with the value of every sensitive one replaced by the mask.
    static func maskHeaders(_ headers: [String: String]) -> [String: String] {
        headers.reduce(into: [:]) { result, pair in
            result[pair.key] = isSensitiveName(pair.key) ? mask : pair.value
        }
    }

    // MARK: - URLs

    /// Hides the userinfo password, sensitive query values and sensitive values in a
    /// `a=b&c=d` fragment. Every other character stays exactly as it was (no re-encoding,
    /// no reordering).
    static func maskURL(_ url: String) -> String {
        let hash = url.firstIndex(of: "#")
        let beforeFragment = hash.map { url[..<$0] } ?? url[...]
        let fragment = hash.map { url[url.index(after: $0)...] }
        let question = beforeFragment.firstIndex(of: "?")
        let locator = question.map { beforeFragment[..<$0] } ?? beforeFragment
        let query = question.map { beforeFragment[beforeFragment.index(after: $0)...] }

        var result = maskUserinfo(in: locator)
        if let query { result += "?" + maskPairs(query) }
        if let fragment {
            result += "#" + (fragment.contains("=") ? maskPairs(fragment) : String(fragment))
        }
        return result
    }

    /// `https://user:pass@host` -> `https://user:••••@host`.
    private static func maskUserinfo(in locator: Substring) -> String {
        guard let scheme = locator.range(of: "://") else { return String(locator) }
        let authorityStart = scheme.upperBound
        let authorityEnd = locator[authorityStart...].firstIndex(of: "/") ?? locator.endIndex
        guard let at = locator[authorityStart..<authorityEnd].lastIndex(of: "@"),
              let colon = locator[authorityStart..<at].firstIndex(of: ":") else { return String(locator) }
        return String(locator[..<locator.index(after: colon)]) + mask + String(locator[at...])
    }

    /// Masks the value of every `name=value` pair whose name is sensitive. Pairs without `=`
    /// and all separators are kept as they are. Used for queries, fragments and form bodies.
    static func maskPairs(_ text: Substring) -> String {
        text.split(separator: "&", omittingEmptySubsequences: false).map { pair -> String in
            guard let equals = pair.firstIndex(of: "=") else { return String(pair) }
            let raw = String(pair[..<equals])
            let name = raw.removingPercentEncoding ?? raw
            return isSensitiveName(name) ? String(pair[...equals]) + mask : String(pair)
        }.joined(separator: "&")
    }

    // MARK: - Bodies

    /// Masks secrets in a body that is about to be copied, shared or stored.
    /// - A form body (`application/x-www-form-urlencoded`) is masked pair by pair.
    /// - JSON that parses within the cap is masked key by key at any depth, byte for byte
    ///   otherwise: when nothing is sensitive the original text comes back unchanged.
    /// - Anything else (truncated JSON, odd text) gets best-effort masking of `"name": "value"`.
    static func maskBody(_ text: String, contentType: String? = nil) -> String {
        if let contentType, contentType.lowercased().contains("application/x-www-form-urlencoded") {
            return maskPairs(text[...])
        }
        if text.utf8.count <= NetworkCapture.bodyCap, let masked = maskParsedJSON(text) { return masked }
        return maskStringPairs(text)
    }

    /// nil when `text` is not a JSON object or array.
    private static func maskParsedJSON(_ text: String) -> String? {
        guard let data = text.data(using: .utf8),
              let parsed = try? JSONSerialization.jsonObject(with: data),
              parsed is [String: Any] || parsed is [Any] else { return nil }
        return String(bytes: JSONKeyScanner.mask(Array(data), with: mask), encoding: .utf8)
    }

    private static let stringPair = try? NSRegularExpression(
        pattern: #""((?:[^"\\]|\\.)*)"(\s*:\s*)"(?:[^"\\]|\\.)*("|$)"#)

    /// Replaces the value in every `"<name>" : "<value>"` whose name is sensitive. An unterminated
    /// value (a body cut at the cap) is masked to its end.
    private static func maskStringPairs(_ text: String) -> String {
        guard let stringPair else { return text }
        let whole = NSRange(text.startIndex..., in: text)
        var output = ""
        var cursor = text.startIndex
        for match in stringPair.matches(in: text, range: whole) {
            guard let all = Range(match.range, in: text),
                  let name = Range(match.range(at: 1), in: text),
                  let colon = Range(match.range(at: 2), in: text),
                  isSensitiveName(jsonUnescaped(String(text[name]))) else { continue }
            // A value cut off at the end of the text has no closing quote to keep.
            let closed = match.range(at: 3).length > 0
            output += text[cursor..<colon.upperBound] + "\"\(mask)" + (closed ? "\"" : "")
            cursor = all.upperBound
        }
        return output + text[cursor...]
    }

    fileprivate static func jsonUnescaped(_ raw: String) -> String {
        guard raw.contains("\\"),
              let data = "[\"\(raw)\"]".data(using: .utf8),
              let array = try? JSONSerialization.jsonObject(with: data) as? [String],
              let first = array.first else { return raw }
        return first
    }

    /// A localStorage value as it is written to disk: wholly masked for a sensitive key,
    /// otherwise masked inside when it holds JSON.
    static func maskStorageValue(_ value: String?, forKey key: String?) -> String? {
        guard let value else { return nil }
        if let key, isSensitiveName(key) { return mask }
        return maskBody(value)
    }
}

/// Replaces the value of every sensitive key in valid JSON, leaving every other byte alone.
private enum JSONKeyScanner {
    private static let quote = UInt8(ascii: "\""), backslash = UInt8(ascii: "\\"), colon = UInt8(ascii: ":")
    private static let space: Set<UInt8> = [0x20, 0x09, 0x0A, 0x0D]
    private static let opening: Set<UInt8> = [UInt8(ascii: "{"), UInt8(ascii: "[")]
    private static let closing: Set<UInt8> = [UInt8(ascii: "}"), UInt8(ascii: "]")]

    static func mask(_ bytes: [UInt8], with mask: String) -> [UInt8] {
        let replacement = Array("\"\(mask)\"".utf8)
        var output: [UInt8] = []
        output.reserveCapacity(bytes.count)
        var index = 0
        while index < bytes.count {
            guard bytes[index] == quote else {
                output.append(bytes[index])
                index += 1
                continue
            }
            let start = index
            let end = stringEnd(bytes, from: start)
            output.append(contentsOf: bytes[start..<end])
            index = end
            // A string followed by a colon is a key.
            let colonIndex = skipSpace(bytes, from: end)
            guard colonIndex < bytes.count, bytes[colonIndex] == colon,
                  let key = String(bytes: bytes[(start + 1)..<(end - 1)], encoding: .utf8),
                  Redactor.isSensitiveName(Redactor.jsonUnescaped(key)) else { continue }
            let valueStart = skipSpace(bytes, from: colonIndex + 1)
            output.append(contentsOf: bytes[end..<valueStart])
            output.append(contentsOf: replacement)
            index = valueEnd(bytes, from: valueStart)
        }
        return output
    }

    /// One past the closing quote of the string starting at `start`.
    private static func stringEnd(_ bytes: [UInt8], from start: Int) -> Int {
        var index = start + 1
        while index < bytes.count {
            if bytes[index] == backslash { index += 2; continue }
            if bytes[index] == quote { return index + 1 }
            index += 1
        }
        return bytes.count
    }

    private static func skipSpace(_ bytes: [UInt8], from start: Int) -> Int {
        var index = start
        while index < bytes.count, space.contains(bytes[index]) { index += 1 }
        return index
    }

    /// One past the JSON value that starts at `start`.
    private static func valueEnd(_ bytes: [UInt8], from start: Int) -> Int {
        guard start < bytes.count else { return start }
        if bytes[start] == quote { return stringEnd(bytes, from: start) }
        var index = start
        if opening.contains(bytes[start]) {
            var depth = 0
            while index < bytes.count {
                let byte = bytes[index]
                if byte == quote { index = stringEnd(bytes, from: index); continue }
                if opening.contains(byte) { depth += 1 }
                if closing.contains(byte) { depth -= 1 }
                index += 1
                if depth == 0 { break }
            }
            return index
        }
        let stops = closing.union(space).union([UInt8(ascii: ",")])
        while index < bytes.count, !stops.contains(bytes[index]) { index += 1 }
        return index
    }
}
