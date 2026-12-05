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
        let characters = Array(name)
        for (offset, character) in characters.enumerated() {
            guard character.isLetter || character.isNumber else {
                if !current.isEmpty { result.append(current) }
                current = ""
                previous = nil
                continue
            }
            if let previous, !current.isEmpty {
                let camel = previous.isLowercase && character.isUppercase
                // Last capital of an acronym followed by a lowercase letter: `OTPCode` -> `OTP`, `Code`.
                let acronym = previous.isUppercase && character.isUppercase
                    && offset + 1 < characters.count && characters[offset + 1].isLowercase
                if camel || acronym {
                    result.append(current)
                    current = ""
                }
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
    static func maskHeaders(_ headers: [HeaderPair]) -> [HeaderPair] {
        headers.map { HeaderPair(name: $0.name, value: maskHeaderValue(name: $0.name, value: $0.value)) }
    }

    /// The mask for a sensitive header name; otherwise the value, run through the URL rule when it
    /// is an absolute `http(s)` URL (`Location`, `Referer`, `Content-Location`).
    static func maskHeaderValue(name: String, value: String) -> String {
        if isSensitiveName(name) { return mask }
        let lower = value.lowercased()
        return lower.hasPrefix("http://") || lower.hasPrefix("https://") ? maskURL(value) : value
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
        if text.utf8.count <= NetworkCapture.bodyCap, !nestsDeeperThan(text, limit: maxParseDepth),
           let masked = maskParsedJSON(text) { return masked }
        return maskStringPairs(text)
    }

    /// Deeper nesting than this is not handed to the system JSON parser (same limit as Android).
    private static let maxParseDepth = 256

    /// Whether brackets outside strings nest deeper than `limit`; one iterative pass.
    private static func nestsDeeperThan(_ text: String, limit: Int) -> Bool {
        let bytes = Array(text.utf8)
        var depth = 0
        var i = 0
        while i < bytes.count {
            switch bytes[i] {
            case UInt8(ascii: "\""):
                guard let end = quotedEnd(bytes, from: i + 1) else { return false }
                i = end
            case UInt8(ascii: "{"), UInt8(ascii: "["):
                depth += 1
                if depth > limit { return true }
            case UInt8(ascii: "}"), UInt8(ascii: "]"):
                depth -= 1
            default: break
            }
            i += 1
        }
        return false
    }

    /// nil when `text` is not a JSON object or array under strict RFC 8259 JSON.
    private static func maskParsedJSON(_ text: String) -> String? {
        let bytes = Array(text.utf8)
        guard StrictJSON.isContainer(bytes) else { return nil }
        return String(bytes: JSONKeyScanner.mask(bytes, with: mask), encoding: .utf8)
    }

    /// Whether `text` is a JSON object or array within the cap and the nesting limit.
    fileprivate static func isJSONContainer(_ text: String) -> Bool {
        guard text.utf8.count <= NetworkCapture.bodyCap, !nestsDeeperThan(text, limit: maxParseDepth) else { return false }
        return StrictJSON.isContainer(Array(text.utf8))
    }

    /// Best-effort `"name" : "value"` masking in one linear pass (no regex, no recursion). At each
    /// quote: a name string (a backslash escapes the next byte), optional whitespace, `:`, optional
    /// whitespace, then a quoted value. A match is consumed whole, sensitive or not. When the name
    /// is sensitive the value's contents become the mask; a value cut off at the end of the text
    /// is masked to the end. An attempt that does not match moves on one byte. A name with no
    /// closing `"` ends the scan, since nothing after it can be told apart from its content.
    ///
    /// Single quotes work like double quotes, so text that only a lenient parser calls JSON
    /// (`{'token': 'abc'}`) is masked too. A name or value closes at the next unescaped quote of
    /// its own kind. A lone apostrophe is just text: it never ends the scan.
    private static func maskStringPairs(_ text: String) -> String {
        let bytes = Array(text.utf8)
        let colon = UInt8(ascii: ":")
        let maskBytes = Array(mask.utf8)
        var output: [UInt8] = []
        var changed = false
        var cursor = 0
        var index = nextQuote(bytes, from: 0)
        while index < bytes.count {
            let nameQuote = bytes[index]
            guard let nameEnd = quotedEnd(bytes, from: index + 1, quote: nameQuote) else {
                if nameQuote == UInt8(ascii: "\"") { break }
                index = nextQuote(bytes, from: index + 1)
                continue
            }
            var at = skipPairSpace(bytes, from: nameEnd + 1)
            guard at < bytes.count, bytes[at] == colon else { index = nextQuote(bytes, from: index + 1); continue }
            at = skipPairSpace(bytes, from: at + 1)
            guard at < bytes.count, isQuote(bytes[at]) else { index = nextQuote(bytes, from: index + 1); continue }
            let valueQuote = bytes[at]
            let valueEnd = quotedEnd(bytes, from: at + 1, quote: valueQuote)
            let next = valueEnd.map { $0 + 1 } ?? bytes.count
            if let name = String(bytes: bytes[(index + 1)..<nameEnd], encoding: .utf8),
               isSensitiveName(jsonUnescaped(name)) {
                if !changed { output.reserveCapacity(bytes.count) }
                changed = true
                output.append(contentsOf: bytes[cursor..<at])
                output.append(valueQuote)
                output.append(contentsOf: maskBytes)
                if valueEnd != nil { output.append(valueQuote) }
                cursor = next
            }
            index = nextQuote(bytes, from: next)
        }
        guard changed else { return text }
        output.append(contentsOf: bytes[cursor...])
        return String(decoding: output, as: UTF8.self)
    }

    private static func isQuote(_ byte: UInt8) -> Bool { byte == UInt8(ascii: "\"") || byte == UInt8(ascii: "'") }

    /// Index of the next `"` or `'` at or after `start`; `bytes.count` when there is none.
    private static func nextQuote(_ bytes: [UInt8], from start: Int) -> Int {
        var i = start
        while i < bytes.count, !isQuote(bytes[i]) { i += 1 }
        return i
    }

    /// Index of the closing `quote` of a string whose contents start at `start`; nil when there is none.
    private static func quotedEnd(_ bytes: [UInt8], from start: Int, quote: UInt8 = UInt8(ascii: "\"")) -> Int? {
        var i = start
        while i < bytes.count {
            let byte = bytes[i]
            if byte == UInt8(ascii: "\\") { i += 2 } else if byte == quote { return i } else { i += 1 }
        }
        return nil
    }

    /// Space, tab, LF, CR, VT, FF: the whitespace both platforms agree on.
    private static func skipPairSpace(_ bytes: [UInt8], from start: Int) -> Int {
        var i = start
        while i < bytes.count, bytes[i] == 0x20 || (0x09...0x0D).contains(bytes[i]) { i += 1 }
        return i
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

    /// A string value that is itself JSON is masked inside this many levels at most.
    private static let maxEmbeddedLevels = 3

    static func mask(_ bytes: [UInt8], with mask: String, level: Int = 0) -> [UInt8] {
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
            index = end
            // A string followed by a colon is a key.
            let colonIndex = skipSpace(bytes, from: end)
            let isKey = colonIndex < bytes.count && bytes[colonIndex] == colon
            if !isKey, level < maxEmbeddedLevels, let embedded = maskedEmbedded(bytes[start..<end], level: level) {
                output.append(contentsOf: embedded)
                continue
            }
            output.append(contentsOf: bytes[start..<end])
            guard isKey,
                  let key = String(bytes: bytes[(start + 1)..<(end - 1)], encoding: .utf8),
                  Redactor.isSensitiveName(Redactor.jsonUnescaped(key)) else { continue }
            let valueStart = skipSpace(bytes, from: colonIndex + 1)
            output.append(contentsOf: bytes[end..<valueStart])
            output.append(contentsOf: replacement)
            index = valueEnd(bytes, from: valueStart)
        }
        return output
    }

    /// A string value holding a JSON object or array: the quoted compact masked JSON when something
    /// inside was masked, nil when it is not JSON or nothing was masked.
    private static func maskedEmbedded(_ literal: ArraySlice<UInt8>, level: Int) -> [UInt8]? {
        guard literal.count > 2, literal.last == quote,
              let raw = String(bytes: literal.dropFirst().dropLast(), encoding: .utf8) else { return nil }
        let text = Redactor.jsonUnescaped(raw)
        let inner = Array(text.utf8)
        guard let first = inner.first(where: { !space.contains($0) }), opening.contains(first),
              let last = inner.last(where: { !space.contains($0) }), closing.contains(last),
              Redactor.isJSONContainer(text) else { return nil }
        let masked = mask(inner, with: Redactor.mask, level: level + 1)
        guard masked != inner else { return nil }
        var output: [UInt8] = [quote]
        var inString = false
        var index = 0
        while index < masked.count {
            let byte = masked[index]
            if inString {
                if byte == backslash, index + 1 < masked.count { output.append(contentsOf: escaped(byte)); index += 1
                    output.append(contentsOf: escaped(masked[index])); index += 1; continue }
                if byte == quote { inString = false }
            } else if byte == quote { inString = true }
            else if space.contains(byte) { index += 1; continue }
            output.append(contentsOf: escaped(byte))
            index += 1
        }
        output.append(quote)
        return output
    }

    /// One byte as it is written inside a JSON string literal.
    private static func escaped(_ byte: UInt8) -> [UInt8] {
        switch byte {
        case quote: return [backslash, quote]
        case backslash: return [backslash, backslash]
        case 0x0A: return Array("\\n".utf8)
        case 0x0D: return Array("\\r".utf8)
        case 0x09: return Array("\\t".utf8)
        case 0..<0x20: return Array(String(format: "\\u%04x", byte).utf8)
        default: return [byte]
        }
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

/// A strict RFC 8259 check, written out because the system parser is lenient: it accepts trailing
/// commas and a byte order mark. No single quotes, comments, trailing commas, unquoted keys, BOM
/// or JSON5. The top-level value must be an object or an array. One pass, no recursion.
enum StrictJSON {
    private enum Expect { case value, valueOrEnd, keyOrEnd, key, colon, afterValue }

    static func isContainer(_ b: [UInt8]) -> Bool {
        var i = 0
        var stack: [UInt8] = []
        var state = Expect.value
        func skipSpace() { while i < b.count, b[i] == 0x20 || b[i] == 0x09 || b[i] == 0x0A || b[i] == 0x0D { i += 1 } }
        skipSpace()
        guard i < b.count, b[i] == UInt8(ascii: "{") || b[i] == UInt8(ascii: "[") else { return false }
        while true {
            skipSpace()
            guard i < b.count else { return false }
            let c = b[i]
            switch state {
            case .value, .valueOrEnd:
                switch c {
                case UInt8(ascii: "{"): stack.append(c); state = .keyOrEnd; i += 1
                case UInt8(ascii: "["): stack.append(c); state = .valueOrEnd; i += 1
                case UInt8(ascii: "]"):
                    guard state == .valueOrEnd, stack.last == UInt8(ascii: "[") else { return false }
                    stack.removeLast(); state = .afterValue; i += 1
                case UInt8(ascii: "\""):
                    guard let end = stringEnd(b, from: i + 1) else { return false }
                    i = end + 1; state = .afterValue
                case UInt8(ascii: "-"), UInt8(ascii: "0")...UInt8(ascii: "9"):
                    guard let end = numberEnd(b, from: i) else { return false }
                    i = end; state = .afterValue
                case UInt8(ascii: "t"): guard literal("true", b, i) else { return false }; i += 4; state = .afterValue
                case UInt8(ascii: "f"): guard literal("false", b, i) else { return false }; i += 5; state = .afterValue
                case UInt8(ascii: "n"): guard literal("null", b, i) else { return false }; i += 4; state = .afterValue
                default: return false
                }
            case .keyOrEnd, .key:
                if c == UInt8(ascii: "\"") {
                    guard let end = stringEnd(b, from: i + 1) else { return false }
                    i = end + 1; state = .colon
                } else if c == UInt8(ascii: "}"), state == .keyOrEnd, stack.last == UInt8(ascii: "{") {
                    stack.removeLast(); state = .afterValue; i += 1
                } else {
                    return false
                }
            case .colon:
                guard c == UInt8(ascii: ":") else { return false }
                state = .value; i += 1
            case .afterValue:
                guard let top = stack.last else { return false }
                if c == UInt8(ascii: ",") {
                    state = top == UInt8(ascii: "{") ? .key : .value
                    i += 1
                } else if (c == UInt8(ascii: "}") && top == UInt8(ascii: "{")) || (c == UInt8(ascii: "]") && top == UInt8(ascii: "[")) {
                    stack.removeLast(); i += 1
                } else {
                    return false
                }
            }
            if stack.isEmpty, state == .afterValue {
                skipSpace()
                return i == b.count
            }
        }
    }

    /// Index of the closing quote; nil for a raw control character, a bad escape or no closing quote.
    private static func stringEnd(_ b: [UInt8], from start: Int) -> Int? {
        var i = start
        while i < b.count {
            let c = b[i]
            if c < 0x20 { return nil }
            if c == UInt8(ascii: "\"") { return i }
            if c == UInt8(ascii: "\\") {
                guard i + 1 < b.count else { return nil }
                switch b[i + 1] {
                case UInt8(ascii: "\""), UInt8(ascii: "\\"), UInt8(ascii: "/"), UInt8(ascii: "b"), UInt8(ascii: "f"),
                     UInt8(ascii: "n"), UInt8(ascii: "r"), UInt8(ascii: "t"):
                    i += 2
                case UInt8(ascii: "u"):
                    guard i + 5 < b.count, b[(i + 2)...(i + 5)].allSatisfy(isHex) else { return nil }
                    i += 6
                default:
                    return nil
                }
            } else {
                i += 1
            }
        }
        return nil
    }

    private static func isHex(_ c: UInt8) -> Bool {
        (0x30...0x39).contains(c) || (0x41...0x46).contains(c) || (0x61...0x66).contains(c)
    }

    /// Index just past a number: `-? (0 | [1-9][0-9]*) (. [0-9]+)? ([eE] [+-]? [0-9]+)?`.
    private static func numberEnd(_ b: [UInt8], from start: Int) -> Int? {
        var i = start
        func digits() -> Bool {
            let first = i
            while i < b.count, (0x30...0x39).contains(b[i]) { i += 1 }
            return i > first
        }
        if b[i] == UInt8(ascii: "-") { i += 1 }
        guard i < b.count else { return nil }
        if b[i] == UInt8(ascii: "0") {
            i += 1
        } else {
            guard (0x31...0x39).contains(b[i]), digits() else { return nil }
        }
        if i < b.count, b[i] == UInt8(ascii: ".") {
            i += 1
            guard digits() else { return nil }
        }
        if i < b.count, b[i] == UInt8(ascii: "e") || b[i] == UInt8(ascii: "E") {
            i += 1
            if i < b.count, b[i] == UInt8(ascii: "+") || b[i] == UInt8(ascii: "-") { i += 1 }
            guard digits() else { return nil }
        }
        return i
    }

    private static func literal(_ word: String, _ b: [UInt8], _ at: Int) -> Bool {
        let w = Array(word.utf8)
        return at + w.count <= b.count && Array(b[at..<(at + w.count)]) == w
    }
}
