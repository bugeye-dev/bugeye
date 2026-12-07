import Foundation

/// What a coloured run of JSON is. Everything outside a run is punctuation.
enum JsonToken: UInt8, CaseIterable {
    case key, string, number, literal
}

/// A coloured run, as UTF-8 offsets into a document's bytes.
struct JsonSpan: Equatable {
    var start: Int32
    var end: Int32
    var token: JsonToken
}

/// Why text is not valid JSON. Lines and columns count from 1; columns count code points.
struct JsonError: Error, Equatable {
    let line: Int
    let column: Int
    let message: String

    var description: String { "Error at line \(line), column \(column): \(message)" }
}

/// Formatted JSON: line contents without their indent, joined by newlines, with a depth per line.
struct JsonLines {
    var bytes: [UInt8] = []
    var lineStarts: [Int32] = [0]
    var depths: [UInt16] = [0]
    var spans: [JsonSpan] = []
}

/// Strict RFC 8259 formatting in one pass: 2-space indent, keys in their order, tokens as received.
enum JsonFormatter {
    enum Outcome {
        case formatted(JsonLines)
        /// The text does not start with `{` or `[`.
        case notContainer
        case invalid(JsonError)
        case tooDeep
    }

    static let maxDepth = 512

    static func format(_ text: String) -> Outcome {
        if let outcome = text.utf8.withContiguousStorageIfAvailable({ format(bytes: $0) }) { return outcome }
        return Array(text.utf8).withUnsafeBufferPointer { format(bytes: $0) }
    }

    /// Nil when valid; `notContainer` text is not checked.
    static func validate(_ text: String) -> JsonError? {
        if case .invalid(let error) = format(text) { return error }
        return nil
    }

    /// The formatted text with its indent, every line after the first starting with `indent`.
    static func formattedText(_ text: String, indent: String = "") -> String? {
        guard case .formatted(let lines) = format(text) else { return nil }
        return lines.indentedText(prefix: indent)
    }

    static func looksLikeJSON(_ text: String) -> Bool {
        let first = text.utf8.first { !isSpace($0) }
        return first == UInt8(ascii: "{") || first == UInt8(ascii: "[")
    }

    // MARK: - The pass

    private enum Expect { case value, key, colon, afterValue }

    private static func format(bytes b: UnsafeBufferPointer<UInt8>) -> Outcome {
        let n = b.count
        var i = 0
        while i < n, isSpace(b[i]) { i += 1 }
        guard i < n, b[i] == openBrace || b[i] == openBracket else { return .notContainer }

        var lines = JsonLines()
        lines.bytes.reserveCapacity(n + n / 8 + 16)
        lines.lineStarts.reserveCapacity(n / 16 + 1)
        lines.depths.reserveCapacity(n / 16 + 1)
        lines.spans.reserveCapacity(n / 8 + 1)
        var stack: [UInt8] = []
        var state = Expect.value

        func fail(_ message: String, at offset: Int) -> Outcome {
            .invalid(position(of: offset, in: b, message: message))
        }
        func newLine() {
            lines.bytes.append(newline)
            lines.lineStarts.append(Int32(lines.bytes.count))
            lines.depths.append(UInt16(stack.count))
        }
        func copy(_ start: Int, _ end: Int, as token: JsonToken?) {
            let from = Int32(lines.bytes.count)
            lines.bytes.append(contentsOf: UnsafeBufferPointer(rebasing: b[start..<end]))
            if let token { lines.spans.append(JsonSpan(start: from, end: Int32(lines.bytes.count), token: token)) }
        }

        while true {
            while i < n, isSpace(b[i]) { i += 1 }
            guard i < n else { return fail("unexpected end", at: n) }
            let c = b[i]
            switch state {
            case .value:
                switch c {
                case openBrace, openBracket:
                    guard stack.count < maxDepth else { return .tooDeep }
                    let closer = c == openBrace ? closeBrace : closeBracket
                    lines.bytes.append(c)
                    var j = i + 1
                    while j < n, isSpace(b[j]) { j += 1 }
                    if j < n, b[j] == closer {
                        lines.bytes.append(closer)
                        i = j + 1
                        state = .afterValue
                    } else {
                        stack.append(c)
                        newLine()
                        i += 1
                        state = c == openBrace ? .key : .value
                    }
                case quote:
                    switch stringEnd(b, from: i) {
                    case .success(let end):
                        copy(i, end, as: .string)
                        i = end
                    case .failure(let error): return fail(error.message, at: error.offset)
                    }
                    state = .afterValue
                case minus, zero...nine:
                    guard let end = numberEnd(b, from: i) else { return fail("invalid number", at: i) }
                    copy(i, end, as: .number)
                    i = end
                    state = .afterValue
                case letterT, letterF, letterN:
                    let word = c == letterT ? trueBytes : c == letterF ? falseBytes : nullBytes
                    guard hasPrefix(b, word, at: i) else { return fail("expected a value", at: i) }
                    copy(i, i + word.count, as: .literal)
                    i += word.count
                    state = .afterValue
                default:
                    return fail("expected a value", at: i)
                }
            case .key:
                guard c == quote else { return fail("expected a key", at: i) }
                switch stringEnd(b, from: i) {
                case .success(let end):
                    copy(i, end, as: .key)
                    i = end
                case .failure(let error): return fail(error.message, at: error.offset)
                }
                state = .colon
            case .colon:
                guard c == colon else { return fail("expected ':'", at: i) }
                lines.bytes.append(colon)
                lines.bytes.append(space)
                i += 1
                state = .value
            case .afterValue:
                let top = stack[stack.count - 1]
                if c == comma {
                    lines.bytes.append(comma)
                    newLine()
                    i += 1
                    state = top == openBrace ? .key : .value
                } else if c == (top == openBrace ? closeBrace : closeBracket) {
                    stack.removeLast()
                    newLine()
                    lines.bytes.append(c)
                    i += 1
                } else {
                    return fail("expected ','", at: i)
                }
            }
            if state == .afterValue, stack.isEmpty {
                while i < n, isSpace(b[i]) { i += 1 }
                return i == n ? .formatted(lines) : fail("unexpected text after the JSON", at: i)
            }
        }
    }

    private struct ScanError: Error {
        let message: String
        let offset: Int
    }

    /// The offset just past the closing quote.
    private static func stringEnd(_ b: UnsafeBufferPointer<UInt8>, from opening: Int) -> Result<Int, ScanError> {
        var i = opening + 1
        let n = b.count
        while i < n {
            let c = b[i]
            if c == quote { return .success(i + 1) }
            if c == backslash {
                guard i + 1 < n else { break }
                switch b[i + 1] {
                case quote, backslash, slash, letterB, letterF, letterN, letterR, letterT:
                    i += 2
                case letterU:
                    guard i + 5 < n, isHex(b[i + 2]), isHex(b[i + 3]), isHex(b[i + 4]), isHex(b[i + 5]) else {
                        return .failure(ScanError(message: "invalid escape", offset: i))
                    }
                    i += 6
                default:
                    return .failure(ScanError(message: "invalid escape", offset: i))
                }
            } else if c < 0x20 {
                // A raw line break almost always means the closing quote is missing.
                if c == newline || c == carriageReturn {
                    return .failure(ScanError(message: "unterminated string", offset: opening))
                }
                return .failure(ScanError(message: "control character in string", offset: i))
            } else {
                i += 1
            }
        }
        return .failure(ScanError(message: "unterminated string", offset: opening))
    }

    /// `-? (0 | [1-9][0-9]*) (. [0-9]+)? ([eE] [+-]? [0-9]+)?`
    private static func numberEnd(_ b: UnsafeBufferPointer<UInt8>, from start: Int) -> Int? {
        let n = b.count
        var i = start
        func digits() -> Bool {
            let first = i
            while i < n, b[i] >= zero, b[i] <= nine { i += 1 }
            return i > first
        }
        if b[i] == minus { i += 1 }
        guard i < n else { return nil }
        if b[i] == zero {
            i += 1
        } else {
            guard digits() else { return nil }
        }
        if i < n, b[i] == dot {
            i += 1
            guard digits() else { return nil }
        }
        if i < n, b[i] == letterE || b[i] == capitalE {
            i += 1
            if i < n, b[i] == plus || b[i] == minus { i += 1 }
            guard digits() else { return nil }
        }
        return i
    }

    private static func hasPrefix(_ b: UnsafeBufferPointer<UInt8>, _ word: [UInt8], at start: Int) -> Bool {
        guard start + word.count <= b.count else { return false }
        for k in 0..<word.count where b[start + k] != word[k] { return false }
        return true
    }

    private static func position(of offset: Int, in b: UnsafeBufferPointer<UInt8>, message: String) -> JsonError {
        var line = 1
        var column = 1
        for k in 0..<min(offset, b.count) {
            if b[k] == newline {
                line += 1
                column = 1
            } else if b[k] & 0xC0 != 0x80 {
                column += 1
            }
        }
        return JsonError(line: line, column: column, message: message)
    }

    static func isSpace(_ c: UInt8) -> Bool { c == space || c == newline || c == carriageReturn || c == tab }
    private static func isHex(_ c: UInt8) -> Bool {
        (c >= zero && c <= nine) || (c >= 0x41 && c <= 0x46) || (c >= 0x61 && c <= 0x66)
    }

    static let quote = UInt8(ascii: "\"")
    static let colon = UInt8(ascii: ":")
    static let comma = UInt8(ascii: ",")
    static let openBrace = UInt8(ascii: "{")
    static let closeBrace = UInt8(ascii: "}")
    static let openBracket = UInt8(ascii: "[")
    static let closeBracket = UInt8(ascii: "]")
    static let newline = UInt8(ascii: "\n")
    static let space = UInt8(ascii: " ")
    private static let tab = UInt8(ascii: "\t")
    private static let carriageReturn = UInt8(ascii: "\r")
    private static let backslash = UInt8(ascii: "\\")
    private static let slash = UInt8(ascii: "/")
    private static let minus = UInt8(ascii: "-")
    private static let plus = UInt8(ascii: "+")
    private static let dot = UInt8(ascii: ".")
    private static let zero = UInt8(ascii: "0")
    private static let nine = UInt8(ascii: "9")
    private static let letterB = UInt8(ascii: "b")
    private static let letterE = UInt8(ascii: "e")
    private static let capitalE = UInt8(ascii: "E")
    private static let letterF = UInt8(ascii: "f")
    private static let letterN = UInt8(ascii: "n")
    private static let letterR = UInt8(ascii: "r")
    private static let letterT = UInt8(ascii: "t")
    private static let letterU = UInt8(ascii: "u")
    private static let trueBytes = Array("true".utf8)
    private static let falseBytes = Array("false".utf8)
    private static let nullBytes = Array("null".utf8)
}

extension JsonLines {
    var lineCount: Int { lineStarts.count }

    func lineEnd(_ line: Int) -> Int {
        line + 1 < lineStarts.count ? Int(lineStarts[line + 1]) - 1 : bytes.count
    }

    /// Every line with two spaces per level; lines after the first also start with `prefix`.
    func indentedText(prefix: String = "") -> String {
        let prefixBytes = Array(prefix.utf8)
        var out: [UInt8] = []
        out.reserveCapacity(bytes.count + depths.reduce(0) { $0 + Int($1) * 2 } + prefixBytes.count * lineCount)
        for line in 0..<lineCount {
            if line > 0 {
                out.append(JsonFormatter.newline)
                out.append(contentsOf: prefixBytes)
            }
            out.append(contentsOf: repeatElement(JsonFormatter.space, count: Int(depths[line]) * 2))
            out.append(contentsOf: bytes[Int(lineStarts[line])..<lineEnd(line)])
        }
        return String(decoding: out, as: UTF8.self)
    }
}
