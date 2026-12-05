import Foundation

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

    static func string(_ id: UUID) -> String { id.uuidString.lowercased() }
}

struct Lossy<Value: Decodable>: Decodable {
    let value: Value?
    init(from decoder: Decoder) throws { value = try? Value(from: decoder) }
}

/// Thrown for content this build doesn't know (unknown enum value or `type`); any other decode failure is a corrupt record.
struct UnknownContentError: Error, Equatable {
    let field: String
    let value: String
}

/// Spec reader rule 5: an unknown enum, `type` or key means not understood; corrupt records count as understood and are dropped on rewrite.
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
            isUnderstood = !(error is UnknownContentError)
        }
    }
}

protocol ReportsUnderstanding {
    var isFullyUnderstood: Bool { get }
}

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

    // Keys only the file has must hold a default (null, false, 0, empty, `"utf8"`); keys only `written` has are ignored.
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

struct AnyKey: CodingKey {
    let stringValue: String
    var intValue: Int? { nil }
    init?(stringValue: String) { self.stringValue = stringValue }
    init?(intValue: Int) { return nil }
}

extension Decoder {
    func hasUnknownKey(besides known: Set<String>) -> Bool {
        guard let container = try? self.container(keyedBy: AnyKey.self) else { return false }
        return container.allKeys.contains { !known.contains($0.stringValue) && $0.stringValue != "format" && $0.stringValue != "version" }
    }
}

extension KeyedDecodingContainer {
    func decodeInstant(forKey key: Key) throws -> Date {
        let value = try decode(Int64.self, forKey: key)
        guard value >= 0 else {
            throw DecodingError.dataCorruptedError(forKey: key, in: self, debugDescription: "negative instant")
        }
        return SpecJSON.date(milliseconds: value)
    }

    func decodeDuration(forKey key: Key) throws -> Int {
        let value = try decode(Int.self, forKey: key)
        guard value >= 0 else {
            throw DecodingError.dataCorruptedError(forKey: key, in: self, debugDescription: "negative duration")
        }
        return value
    }

    func decodeUUID(forKey key: Key) throws -> UUID {
        let text = try decode(String.self, forKey: key)
        guard let id = UUID(uuidString: text) else {
            throw DecodingError.dataCorruptedError(forKey: key, in: self, debugDescription: "not a UUID")
        }
        return id
    }
}

/// F4: one runaway field must not grow a record or a file without bound.
enum FieldCap {
    static let message = 64 * 1024
    static let stackTrace = 64 * 1024
    static let propertyMap = 64 * 1024
    static let storageValue = 32 * 1024
    static let marker = " …[truncated]"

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

    /// Keys in sorted order until the budget is spent; the value that crosses it is cut, the rest dropped.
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
