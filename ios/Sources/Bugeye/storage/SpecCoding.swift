import Foundation

/// Shared JSON conventions of spec v1: epoch-millisecond instants, lowercase UUIDs, capped fields.
enum SpecJSON {
    static func makeEncoder() -> JSONEncoder {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
        encoder.dateEncodingStrategy = .millisecondsSince1970
        return encoder
    }

    static func makeDecoder() -> JSONDecoder {
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .millisecondsSince1970
        return decoder
    }

    static func milliseconds(_ date: Date) -> Int64 {
        Int64((date.timeIntervalSince1970 * 1000).rounded())
    }

    static func date(milliseconds: Int64) -> Date {
        Date(timeIntervalSince1970: Double(milliseconds) / 1000)
    }

    /// Writers emit lowercase ids.
    static func string(_ id: UUID) -> String { id.uuidString.lowercased() }
}

/// Decodes one array element without letting a bad one fail the whole array: a bad record is skipped.
struct Lossy<Value: Decodable>: Decodable {
    let value: Value?
    init(from decoder: Decoder) throws { value = try? Value(from: decoder) }
}

extension KeyedDecodingContainer {
    /// An instant: integer epoch milliseconds, not negative.
    func decodeInstant(forKey key: Key) throws -> Date {
        let value = try decode(Int64.self, forKey: key)
        guard value >= 0 else {
            throw DecodingError.dataCorruptedError(forKey: key, in: self, debugDescription: "negative instant")
        }
        return SpecJSON.date(milliseconds: value)
    }

    /// A duration: integer milliseconds, not negative.
    func decodeDuration(forKey key: Key) throws -> Int {
        let value = try decode(Int.self, forKey: key)
        guard value >= 0 else {
            throw DecodingError.dataCorruptedError(forKey: key, in: self, debugDescription: "negative duration")
        }
        return value
    }

    /// A UUID string, any case.
    func decodeUUID(forKey key: Key) throws -> UUID {
        let text = try decode(String.self, forKey: key)
        guard let id = UUID(uuidString: text) else {
            throw DecodingError.dataCorruptedError(forKey: key, in: self, debugDescription: "not a UUID")
        }
        return id
    }
}

/// Per-field size limits (F4): one runaway field must not grow a record, or a file, without bound.
enum FieldCap {
    static let message = 64 * 1024
    static let stackTrace = 64 * 1024
    static let propertyMap = 64 * 1024
    static let storageValue = 32 * 1024
    static let marker = " …[truncated]"

    /// `text` as is when it fits `limit` UTF-8 bytes; otherwise cut on a character boundary so that
    /// the result, ending in ` …[truncated]`, is at most `limit` bytes.
    static func truncate(_ text: String, toBytes limit: Int) -> String {
        guard text.utf8.count > limit else { return text }
        let room = max(0, limit - marker.utf8.count)
        var used = 0
        var kept = String.UnicodeScalarView()
        for scalar in text.unicodeScalars {
            let size = String(scalar).utf8.count
            if used + size > room { break }
            used += size
            kept.append(scalar)
        }
        return String(kept) + marker
    }

    static func truncate(_ text: String?, toBytes limit: Int) -> String? {
        text.map { truncate($0, toBytes: limit) }
    }

    /// An event property map whose keys and values together fit `limit` bytes. Keys are kept in
    /// sorted order until the budget is spent; the value that crosses it is cut, the rest are dropped.
    static func capProperties(_ properties: [String: String], toBytes limit: Int = propertyMap) -> [String: String] {
        let total = properties.reduce(0) { $0 + $1.key.utf8.count + $1.value.utf8.count }
        guard total > limit else { return properties }
        var kept: [String: String] = [:]
        var remaining = limit
        for key in properties.keys.sorted() {
            let keySize = key.utf8.count
            guard remaining > keySize else { break }
            remaining -= keySize
            let value = truncate(properties[key] ?? "", toBytes: remaining)
            kept[key] = value
            remaining -= value.utf8.count
        }
        return kept
    }
}
