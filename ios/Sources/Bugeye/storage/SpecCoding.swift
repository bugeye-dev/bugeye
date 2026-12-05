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

/// Decoders report content they do not know (an unknown enum value or `type`) with a
/// `DecodingError.dataCorrupted` whose description starts with this prefix. Anything else that
/// fails is a corrupt record.
enum NotUnderstood {
    static let prefix = "unknown "

    static func isUnknownValue(_ error: Error) -> Bool {
        guard case DecodingError.dataCorrupted(let context) = error else { return false }
        return context.debugDescription.hasPrefix(prefix)
    }
}

/// Like `Lossy`, but also tells whether this build understood the whole record (spec reader rule 5).
/// A record is not understood when it was skipped for an unknown enum value or `type`, or when it
/// decoded but carries a key or value that re-encoding does not reproduce (an unknown key).
/// Defaults and nulls count as equal and UUIDs compare in lowercase. Corrupt records (bad JSON,
/// missing required fields) are skipped and count as understood: they are dropped on rewrite.
struct LossyRecord<Value: Codable>: Decodable {
    let value: Value?
    let isUnderstood: Bool

    init(from decoder: Decoder) throws {
        do {
            let decoded = try Value(from: decoder)
            value = decoded
            if let original = try? JSONValue(from: decoder),
               let data = try? SpecJSON.makeEncoder().encode(decoded),
               let again = try? JSONDecoder().decode(JSONValue.self, from: data) {
                isUnderstood = original.isCovered(by: again)
            } else {
                isUnderstood = true
            }
        } catch {
            value = nil
            isUnderstood = !NotUnderstood.isUnknownValue(error)
        }
    }
}

/// Document bodies that can say whether this build understood everything in the file.
protocol ReportsUnderstanding {
    var isFullyUnderstood: Bool { get }
}

/// Any JSON value, for comparing a file's record with what this build would write back.
enum JSONValue: Decodable, Equatable {
    case null
    case bool(Bool)
    case number(Double)
    case string(String)
    case array([JSONValue])
    case object([String: JSONValue])

    init(from decoder: Decoder) throws {
        let c = try decoder.singleValueContainer()
        if c.decodeNil() { self = .null }
        else if let value = try? c.decode(Bool.self) { self = .bool(value) }
        else if let value = try? c.decode(Double.self) { self = .number(value) }
        else if let value = try? c.decode(String.self) { self = .string(value) }
        else if let value = try? c.decode([JSONValue].self) { self = .array(value) }
        else { self = .object(try c.decode([String: JSONValue].self)) }
    }

    /// True when everything in `self` (what the file says) is present in `written` (what this build
    /// would write): keys the file has and `written` lacks are fine only when they hold a default
    /// (null, false, 0, empty, `"utf8"`); keys only `written` has (defaults it adds) are ignored.
    func isCovered(by written: JSONValue) -> Bool {
        switch (self, written) {
        case (.object(let mine), .object(let theirs)):
            return mine.allSatisfy { key, value in
                if let other = theirs[key] { return value.isCovered(by: other) }
                return value.isDefault
            }
        case (.array(let mine), .array(let theirs)):
            return mine.count == theirs.count && zip(mine, theirs).allSatisfy { $0.isCovered(by: $1) }
        case (.string(let mine), .string(let theirs)):
            return mine == theirs || (UUID(uuidString: mine) != nil && mine.lowercased() == theirs)
        case (.null, .null), (.bool, .bool), (.number, .number):
            return self == written
        default:
            return false
        }
    }

    private var isDefault: Bool {
        switch self {
        case .null: return true
        case .bool(let value): return !value
        case .number(let value): return value == 0
        case .string(let value): return value.isEmpty || value == "utf8"
        case .array(let value): return value.isEmpty
        case .object(let value): return value.isEmpty
        }
    }
}

/// A coding key for any name, to list the keys a JSON object has.
struct AnyKey: CodingKey {
    let stringValue: String
    var intValue: Int? { nil }
    init?(stringValue: String) { self.stringValue = stringValue }
    init?(intValue: Int) { return nil }
}

extension Decoder {
    /// True when the JSON object being decoded has a key outside `known` (plus `format` and `version`).
    func hasUnknownKey(besides known: Set<String>) -> Bool {
        guard let container = try? self.container(keyedBy: AnyKey.self) else { return false }
        return container.allKeys.contains { !known.contains($0.stringValue) && $0.stringValue != "format" && $0.stringValue != "version" }
    }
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
