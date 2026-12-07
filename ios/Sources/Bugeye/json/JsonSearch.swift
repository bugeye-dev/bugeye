import Foundation

/// Where a query matched, as byte ranges into a document, in order.
struct JsonMatches: Equatable {
    var ranges: [Range<Int>] = []
    /// True when the search stopped at `limit`.
    var capped = false

    static let limit = 10_000

    var count: Int { ranges.count }
    var isEmpty: Bool { ranges.isEmpty }

    /// The matches inside `start..<end`, clipped to it, and the clipped current one if it is there.
    func marks(from start: Int, to end: Int, current: Int?) -> (all: [Range<Int>], current: Range<Int>?) {
        var low = 0
        var high = ranges.count
        while low < high {
            let mid = (low + high) / 2
            if ranges[mid].upperBound <= start { low = mid + 1 } else { high = mid }
        }
        var all: [Range<Int>] = []
        var currentMark: Range<Int>?
        var index = low
        while index < ranges.count, ranges[index].lowerBound < end {
            let clipped = max(ranges[index].lowerBound, start)..<min(ranges[index].upperBound, end)
            all.append(clipped)
            if index == current { currentMark = clipped }
            index += 1
        }
        return (all, currentMark)
    }
}

/// Case-insensitive find over a document's rows. Slow for big documents: call it off the main thread.
enum JsonSearch {
    static func find(_ query: String, in document: JsonDocument, limit: Int = JsonMatches.limit) -> JsonMatches {
        guard !query.trimmingCharacters(in: .whitespaces).isEmpty, !query.contains(where: \.isNewline) else {
            return JsonMatches()
        }
        var matches = JsonMatches()
        let needle = fold(Array(query.utf8))
        let haystack = document.folded
        haystack.withUnsafeBufferPointer { hay in
            needle.withUnsafeBufferPointer { pin in
                guard let hayBase = hay.baseAddress, let pinBase = pin.baseAddress else { return }
                var from = 0
                while from < hay.count {
                    guard let found = memmem(hayBase + from, hay.count - from, pinBase, pin.count) else { break }
                    let at = hayBase.distance(to: UnsafePointer(found.assumingMemoryBound(to: UInt8.self)))
                    guard matches.count < limit else {
                        matches.capped = true
                        break
                    }
                    matches.ranges.append(at..<(at + pin.count))
                    from = at + pin.count
                }
            }
        }
        return matches
    }

    /// Lower-cases every letter whose lower case is as long in UTF-8, so offsets still line up.
    static func fold(_ bytes: [UInt8]) -> [UInt8] {
        var out = bytes
        out.withUnsafeMutableBufferPointer { b in
            var i = 0
            while i < b.count {
                let lead = b[i]
                if lead < 0x80 {
                    if lead >= 0x41 && lead <= 0x5A { b[i] = lead | 0x20 }
                    i += 1
                    continue
                }
                let length = lead >= 0xF0 ? 4 : lead >= 0xE0 ? 3 : lead >= 0xC0 ? 2 : 1
                guard length > 1, i + length <= b.count else {
                    i += 1
                    continue
                }
                var value = UInt32(lead) & (0xFF >> (length + 1))
                for k in 1..<length { value = value << 6 | UInt32(b[i + k] & 0x3F) }
                if let scalar = Unicode.Scalar(value) {
                    let lower = scalar.properties.lowercaseMapping.unicodeScalars
                    if lower.count == 1, let first = lower.first, first != scalar, first.utf8.count == length {
                        for (k, byte) in first.utf8.enumerated() { b[i + k] = byte }
                    }
                }
                i += length
            }
        }
        return out
    }
}

/// Find in body: searches a moment after typing stops, off the main thread, and steps through the matches.
@MainActor
final class BodyFind: ObservableObject {
    @Published private(set) var matches = JsonMatches()
    @Published private(set) var current = 0
    /// True once a non-blank query has been searched.
    @Published private(set) var isActive = false
    /// Bumped whenever the current match should scroll into view.
    @Published private(set) var scrollRequest = 0

    private(set) var typed = ""
    private var document: JsonDocument?
    private var pending: Task<Void, Never>?
    private var keepPlace = false

    static let debounce: UInt64 = 120_000_000

    init(query: String = "") {
        typed = query
    }

    var currentRange: Range<Int>? { matches.ranges.indices.contains(current) ? matches.ranges[current] : nil }

    var counter: String {
        guard !matches.isEmpty else { return "No matches" }
        return "\((current + 1).formatted()) of \(matches.count.formatted())\(matches.capped ? "+" : "")"
    }

    /// Searches `document` for what was typed. `keepingPlace` holds the current match still, for text being edited.
    func attach(_ document: JsonDocument, keepingPlace: Bool = false) {
        guard self.document !== document else { return }
        self.document = document
        keepPlace = keepingPlace
        pending?.cancel()
        if Self.isSmall(document) {
            publish(JsonSearch.find(typed, in: document), for: typed)
        } else {
            schedule(after: 0)
        }
    }

    func type(_ text: String) {
        guard text != typed else { return }
        typed = text
        keepPlace = false
        schedule(after: Self.debounce)
    }

    func step(_ delta: Int) {
        guard !matches.isEmpty else { return }
        current = (current + delta + matches.count) % matches.count
        scrollRequest += 1
    }

    private func schedule(after delay: UInt64) {
        pending?.cancel()
        pending = Task { [weak self] in
            if delay > 0 { try? await Task.sleep(nanoseconds: delay) }
            guard !Task.isCancelled else { return }
            await self?.run()
        }
    }

    private func run() async {
        guard let document else { return }
        let query = typed
        let found =
            Self.isSmall(document)
            ? JsonSearch.find(query, in: document)
            : await Task.detached(priority: .userInitiated) { JsonSearch.find(query, in: document) }.value
        guard query == typed, document === self.document, !Task.isCancelled else { return }
        publish(found, for: query)
    }

    private func publish(_ found: JsonMatches, for query: String) {
        matches = found
        isActive = !query.trimmingCharacters(in: .whitespaces).isEmpty
        if keepPlace {
            current = min(current, max(found.count - 1, 0))
        } else {
            current = 0
            if !found.isEmpty { scrollRequest += 1 }
        }
    }

    /// Small bodies are searched on the spot; hopping threads would cost more than the search.
    private static func isSmall(_ document: JsonDocument) -> Bool { document.bytes.count <= JsonDocument.instantBytes }
}
