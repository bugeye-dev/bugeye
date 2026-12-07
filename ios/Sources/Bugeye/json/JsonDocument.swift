import Foundation

/// Text prepared once for the JSON views: rows to draw lazily, a depth per row and colour runs.
///
/// Immutable after it is built, so it is built off the main thread and shared freely.
final class JsonDocument: @unchecked Sendable {
    enum Kind: Equatable {
        /// Formatted JSON with guides and colours.
        case json
        /// Shown as received. `note` is the quiet line under it, if any.
        case text(note: String?)
    }

    enum Source {
        /// Raw text: JSON is formatted, anything else is shown as received.
        case raw
        /// Text already indented two spaces per level, such as a pretty-printed map; coloured as it is.
        case indented
    }

    static let notValidNote = "Not valid JSON, shown as received"
    static let tooDeepNote = "Nested too deeply to format, shown as received"
    /// Longer lines are drawn as several rows, so no single text layout gets huge.
    static let maxRowBytes = 1_024
    /// Smaller texts are prepared on the spot and never show a loader.
    static let instantBytes = 16_384

    let kind: Kind
    let bytes: [UInt8]
    let rowStarts: [Int32]
    let rowEnds: [Int32]
    let rowDepths: [UInt16]
    /// True where a row carries on the line above it.
    let rowContinues: [Bool]
    let spans: [JsonSpan]
    /// The text as it came in.
    let received: String

    var rowCount: Int { rowStarts.count }
    var isJSON: Bool { kind == .json }
    var note: String? {
        if case .text(let note) = kind { return note }
        return nil
    }

    private init(
        kind: Kind, bytes: [UInt8], lineStarts: [Int32], lineEnds: [Int32], depths: [UInt16], spans: [JsonSpan],
        received: String
    ) {
        self.kind = kind
        self.bytes = bytes
        self.spans = spans
        self.received = received
        var starts: [Int32] = []
        var ends: [Int32] = []
        var rowDepths: [UInt16] = []
        var continues: [Bool] = []
        starts.reserveCapacity(lineStarts.count)
        ends.reserveCapacity(lineStarts.count)
        rowDepths.reserveCapacity(lineStarts.count)
        continues.reserveCapacity(lineStarts.count)
        for line in 0..<lineStarts.count {
            var start = Int(lineStarts[line])
            let end = Int(lineEnds[line])
            var first = true
            repeat {
                let cut = end - start > Self.maxRowBytes ? Self.cut(bytes, from: start, before: end) : end
                starts.append(Int32(start))
                ends.append(Int32(cut))
                rowDepths.append(depths[line])
                continues.append(!first)
                first = false
                start = cut
            } while start < end
        }
        rowStarts = starts
        rowEnds = ends
        self.rowDepths = rowDepths
        rowContinues = continues
    }

    /// Prepares `text`. Slow for big bodies: call it off the main thread.
    static func make(_ text: String, source: Source = .raw) -> JsonDocument {
        if source == .indented, JsonFormatter.looksLikeJSON(text) { return indented(text) }
        switch JsonFormatter.format(text) {
        case .formatted(let lines):
            let ends = (0..<lines.lineCount).map { Int32(lines.lineEnd($0)) }
            return JsonDocument(
                kind: .json, bytes: lines.bytes, lineStarts: lines.lineStarts, lineEnds: ends, depths: lines.depths,
                spans: lines.spans, received: text)
        case .notContainer:
            return plain(text, note: nil)
        case .tooDeep:
            return plain(text, note: tooDeepNote)
        case .invalid:
            return plain(text, note: text.hasSuffix(FieldCap.marker) ? nil : notValidNote)
        }
    }

    /// What Copy puts on the pasteboard: the formatted text with its indent, or the text as received.
    var copyText: String {
        guard isJSON else { return received }
        var out: [UInt8] = []
        out.reserveCapacity(bytes.count + rowDepths.reduce(0) { $0 + Int($1) * 2 })
        for row in 0..<rowCount {
            if !rowContinues[row] {
                if row > 0 { out.append(JsonFormatter.newline) }
                out.append(contentsOf: repeatElement(JsonFormatter.space, count: Int(rowDepths[row]) * 2))
            }
            out.append(contentsOf: bytes[Int(rowStarts[row])..<Int(rowEnds[row])])
        }
        return String(decoding: out, as: UTF8.self)
    }

    func isFor(_ text: String) -> Bool { received == text }

    private let foldLock = NSLock()
    private var foldedBytes: [UInt8]?

    /// The bytes with letters in lower case, made on the first search.
    var folded: [UInt8] {
        foldLock.lock()
        defer { foldLock.unlock() }
        if let foldedBytes { return foldedBytes }
        let out = JsonSearch.fold(bytes)
        foldedBytes = out
        return out
    }

    func rowText(_ row: Int) -> String {
        String(decoding: bytes[Int(rowStarts[row])..<Int(rowEnds[row])], as: UTF8.self)
    }

    /// The row holding `offset`, by binary search.
    func row(containing offset: Int) -> Int {
        var low = 0
        var high = rowCount - 1
        while low < high {
            let mid = (low + high + 1) / 2
            if Int(rowStarts[mid]) <= offset { low = mid } else { high = mid - 1 }
        }
        return low
    }

    /// The row cut into runs: each a byte range and its token, nil for punctuation or plain text.
    func runs(row: Int) -> [(range: Range<Int>, token: JsonToken?)] {
        let start = Int(rowStarts[row])
        let end = Int(rowEnds[row])
        guard start < end else { return [] }
        var result: [(range: Range<Int>, token: JsonToken?)] = []
        var cursor = start
        var index = firstSpan(endingAfter: start)
        while index < spans.count, Int(spans[index].start) < end {
            let span = spans[index]
            let from = max(Int(span.start), start)
            let to = min(Int(span.end), end)
            if cursor < from { result.append((cursor..<from, nil)) }
            result.append((from..<to, span.token))
            cursor = to
            index += 1
        }
        if cursor < end { result.append((cursor..<end, nil)) }
        return result
    }

    private func firstSpan(endingAfter offset: Int) -> Int {
        var low = 0
        var high = spans.count
        while low < high {
            let mid = (low + high) / 2
            if Int(spans[mid].end) <= offset { low = mid + 1 } else { high = mid }
        }
        return low
    }

    // MARK: - Building

    /// Text as received, with offsets that match its own UTF-8 bytes.
    static func plain(_ text: String, note: String? = nil) -> JsonDocument {
        let bytes = Array(text.utf8)
        var starts: [Int32] = [0]
        var ends: [Int32] = []
        bytes.withUnsafeBufferPointer { buffer in
            for offset in 0..<buffer.count where buffer[offset] == JsonFormatter.newline {
                let lineEnd = offset > 0 && buffer[offset - 1] == UInt8(ascii: "\r") ? offset - 1 : offset
                ends.append(Int32(max(lineEnd, Int(starts[starts.count - 1]))))
                starts.append(Int32(offset + 1))
            }
        }
        ends.append(Int32(bytes.count))
        return JsonDocument(
            kind: .text(note: note), bytes: bytes, lineStarts: starts, lineEnds: ends,
            depths: Array(repeating: 0, count: starts.count), spans: [], received: text)
    }

    private static func indented(_ text: String) -> JsonDocument {
        var bytes: [UInt8] = []
        var starts: [Int32] = []
        var ends: [Int32] = []
        var depths: [UInt16] = []
        var spans: [JsonSpan] = []
        for line in text.split(separator: "\n", omittingEmptySubsequences: false) {
            let utf8 = Array(line.utf8)
            let indent = utf8.prefix { $0 == JsonFormatter.space }.count
            if !starts.isEmpty { bytes.append(JsonFormatter.newline) }
            let base = bytes.count
            starts.append(Int32(base))
            depths.append(UInt16(min(indent / 2, Int(UInt16.max))))
            bytes.append(contentsOf: utf8[indent...])
            ends.append(Int32(bytes.count))
            utf8.withUnsafeBufferPointer { buffer in
                JsonTokenizer.scanLine(buffer, from: indent, to: buffer.count, offset: base - indent, into: &spans)
            }
        }
        return JsonDocument(
            kind: .json, bytes: bytes, lineStarts: starts, lineEnds: ends, depths: depths, spans: spans,
            received: text)
    }

    /// Where to end a row that starts at `start`: after a space or comma near the limit, else at a scalar edge.
    private static func cut(_ bytes: [UInt8], from start: Int, before end: Int) -> Int {
        let limit = start + maxRowBytes
        var at = limit
        while at > limit - 64 {
            let byte = bytes[at - 1]
            if byte == JsonFormatter.space || byte == JsonFormatter.comma { return at }
            at -= 1
        }
        at = limit
        while at > start + 1, bytes[at] & 0xC0 == 0x80 { at -= 1 }
        return at
    }

    // MARK: - Cache

    private static let cache: NSCache<NSString, JsonDocument> = {
        let cache = NSCache<NSString, JsonDocument>()
        cache.countLimit = 24
        return cache
    }()

    static func cached(_ key: String) -> JsonDocument? { cache.object(forKey: key as NSString) }

    static func store(_ document: JsonDocument, for key: String) {
        cache.setObject(document, forKey: key as NSString)
    }
}

/// Colours a single line without parsing it, for text that is already laid out or still being typed.
enum JsonTokenizer {
    /// Appends runs for `b[from..<to]`, shifting offsets by `offset`.
    static func scanLine(
        _ b: UnsafeBufferPointer<UInt8>, from: Int, to end: Int, offset: Int, into spans: inout [JsonSpan]
    ) {
        var i = from
        func add(_ start: Int, _ stop: Int, _ token: JsonToken) {
            spans.append(JsonSpan(start: Int32(start + offset), end: Int32(stop + offset), token: token))
        }
        while i < end {
            let c = b[i]
            if c == JsonFormatter.quote {
                var j = i + 1
                while j < end, b[j] != JsonFormatter.quote { j += b[j] == UInt8(ascii: "\\") ? 2 : 1 }
                let stop = min(j + 1, end)
                var next = stop
                while next < end, b[next] == JsonFormatter.space || b[next] == UInt8(ascii: "\t") { next += 1 }
                add(i, stop, next < end && b[next] == JsonFormatter.colon ? .key : .string)
                i = stop
                continue
            }
            let startsWord = i == from || !isWordByte(b[i - 1])
            if startsWord, isDigit(c) || (c == UInt8(ascii: "-") && i + 1 < end && isDigit(b[i + 1])) {
                var j = i + 1
                while j < end, isNumberByte(b[j]) { j += 1 }
                if j < end, isWordByte(b[j]) || b[j] == JsonFormatter.colon {
                    // A date or an identifier, not a number: leave the whole word plain.
                    while j < end, !isBreak(b[j]) { j += 1 }
                } else {
                    add(i, j, .number)
                }
                i = j
                continue
            }
            if startsWord, let length = literalLength(b, at: i, end: end) {
                add(i, i + length, .literal)
                i += length
                continue
            }
            i += 1
        }
    }

    private static let literals = [Array("true".utf8), Array("false".utf8), Array("null".utf8)]

    private static func literalLength(_ b: UnsafeBufferPointer<UInt8>, at i: Int, end: Int) -> Int? {
        for word in literals where i + word.count <= end {
            var same = true
            for k in 0..<word.count where b[i + k] != word[k] {
                same = false
                break
            }
            if same, i + word.count == end || !isWordByte(b[i + word.count]) { return word.count }
        }
        return nil
    }

    private static func isBreak(_ c: UInt8) -> Bool {
        c == JsonFormatter.space || c == JsonFormatter.comma || c == JsonFormatter.quote || c == 0x09 || c == 0x7B
            || c == 0x7D || c == 0x5B || c == 0x5D
    }

    private static func isDigit(_ c: UInt8) -> Bool { c >= 0x30 && c <= 0x39 }
    private static func isNumberByte(_ c: UInt8) -> Bool {
        isDigit(c) || c == 0x2E || c == 0x65 || c == 0x45 || c == 0x2B || c == 0x2D
    }
    private static func isWordByte(_ c: UInt8) -> Bool {
        isDigit(c) || (c | 0x20 >= 0x61 && c | 0x20 <= 0x7A) || c == 0x5F || c >= 0x80
    }
}
