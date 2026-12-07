import Foundation

/// A property value with its JSON type kept. See "Property values" in the spec.
enum EventValue: Equatable, Sendable {
    case null
    case bool(Bool)
    case int(Int64)
    case uint(UInt64)
    case double(Double)
    case string(String)
    case array([EventValue])
    case object([String: EventValue])

    /// Containers nest this many levels below the top-level object; deeper ones become JSON text.
    static let maxNesting = 4
    /// Deeper than this, a value is replaced by `tooDeep` instead of being described.
    private static let hardLimit = 64

    static func properties(from raw: [String: Any]) -> [String: EventValue] {
        var map: [String: EventValue] = [:]
        for (key, value) in raw { map[key] = make(value, level: 1, limited: true, path: []) }
        return capped(map)
    }

    static let tooDeep = "<nested too deep>"

    /// `path` holds the Foundation containers above this value, so one that holds itself stops.
    private static func make(_ value: Any, level: Int, limited: Bool, path: [ObjectIdentifier]) -> EventValue {
        if let unwrapped = unwrapOptional(value) { return make(unwrapped, level: level, limited: limited, path: path) }
        if value is NSNull { return .null }
        if let number = value as? NSNumber { return fromNumber(number) }
        if let text = value as? String { return .string(text) }
        if let date = value as? Date { return .string(isoFormatter.string(from: date)) }
        if let dictionary = value as? [AnyHashable: Any] {
            guard let depth = depthCheck(value, level, limited: limited, path: path) else { return .string(tooDeep) }
            if depth { return .string(make(value, level: 1, limited: false, path: path).jsonText) }
            let inner = path + identity(of: value)
            return .object(
                Dictionary(
                    dictionary.map {
                        (String(describing: $0.key), make($0.value, level: level + 1, limited: limited, path: inner))
                    },
                    uniquingKeysWith: { first, _ in first }))
        }
        if let array = value as? [Any] {
            guard let depth = depthCheck(value, level, limited: limited, path: path) else { return .string(tooDeep) }
            if depth { return .string(make(value, level: 1, limited: false, path: path).jsonText) }
            let inner = path + identity(of: value)
            return .array(array.map { make($0, level: level + 1, limited: limited, path: inner) })
        }
        return .string(String(describing: value))
    }

    /// Nil: too deep or already on the path. True: write this container as text. False: keep it.
    private static func depthCheck(_ value: Any, _ level: Int, limited: Bool, path: [ObjectIdentifier]) -> Bool? {
        if level > hardLimit || identity(of: value).contains(where: path.contains) { return nil }
        return limited && level > maxNesting
    }

    // Swift arrays and dictionaries are values and can't hold themselves; only class instances can.
    private static func identity(of value: Any) -> [ObjectIdentifier] {
        type(of: value) is AnyClass ? [ObjectIdentifier(value as AnyObject)] : []
    }

    private static func fromNumber(_ number: NSNumber) -> EventValue {
        // A Swift Bool and an NSNumber(1) both answer true to `as? Bool`; only CFBoolean is a real boolean.
        if CFGetTypeID(number) == CFBooleanGetTypeID() { return .bool(number.boolValue) }
        switch String(cString: number.objCType) {
        case "d", "f":
            let double =
                String(cString: number.objCType) == "f"
                ? Double("\(number.floatValue)") ?? number.doubleValue
                : number.doubleValue
            if double.isNaN { return .string("NaN") }
            if double.isInfinite { return .string(double < 0 ? "-Infinity" : "Infinity") }
            return .double(double)
        case "Q", "L":
            let value = number.uint64Value
            return value > UInt64(Int64.max) ? .uint(value) : .int(Int64(value))
        default:
            return .int(number.int64Value)
        }
    }

    private static func unwrapOptional(_ value: Any) -> Any? {
        let mirror = Mirror(reflecting: value)
        guard mirror.displayStyle == .optional else { return nil }
        return mirror.children.first?.value ?? NSNull()
    }

    private static let isoFormatter: ISO8601DateFormatter = {
        let formatter = ISO8601DateFormatter()
        formatter.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        formatter.timeZone = TimeZone(identifier: "UTC")
        return formatter
    }()

    /// Keys go in sorted order; whatever crosses the limit is cut and the rest dropped.
    static func capped(_ map: [String: EventValue], toBytes limit: Int = FieldCap.propertyMap) -> [String: EventValue] {
        var remaining = limit
        guard case .object(let kept) = EventValue.object(map).capped(&remaining) else { return map }
        return kept
    }

    private func capped(_ remaining: inout Int) -> EventValue {
        switch self {
        case .string(let text):
            let cut = FieldCap.truncate(text, toBytes: max(0, remaining))
            remaining -= cut.utf8.count
            return .string(cut)
        case .array(let items):
            var kept: [EventValue] = []
            for item in items {
                guard remaining > 0 else { break }
                kept.append(item.capped(&remaining))
            }
            return .array(kept)
        case .object(let map):
            var kept: [String: EventValue] = [:]
            for key in map.keys.sorted() {
                guard remaining > key.utf8.count else { break }
                remaining -= key.utf8.count
                kept[key] = map[key]?.capped(&remaining)
            }
            return .object(kept)
        default:
            remaining -= displayText.utf8.count
            return self
        }
    }

    /// Sensitive keys at any depth are masked, and so is a string that holds JSON.
    func masked() -> EventValue {
        switch self {
        case .object(let map):
            return .object(
                map.reduce(into: [:]) { result, pair in
                    result[pair.key] = Redactor.isSensitiveName(pair.key) ? .string(Redactor.mask) : pair.value.masked()
                })
        case .array(let items):
            return .array(items.map { $0.masked() })
        case .string(let text):
            return Redactor.isJSONContainer(text) ? .string(Redactor.maskBody(text)) : self
        default:
            return self
        }
    }

    static func masked(_ map: [String: EventValue]) -> [String: EventValue] {
        guard case .object(let masked) = EventValue.object(map).masked() else { return map }
        return masked
    }

    var foundation: Any {
        switch self {
        case .null: return NSNull()
        case .bool(let value): return value
        case .int(let value): return value
        case .uint(let value): return value
        case .double(let value): return value
        case .string(let value): return value
        case .array(let items): return items.map(\.foundation)
        case .object(let map): return map.mapValues(\.foundation)
        }
    }

    static func foundation(_ map: [String: EventValue]) -> [String: Any] {
        map.mapValues(\.foundation)
    }

    var jsonText: String { text(options: [.sortedKeys, .withoutEscapingSlashes]) }

    var prettyText: String { text(options: [.sortedKeys, .withoutEscapingSlashes, .prettyPrinted]) }

    private func text(options: JSONSerialization.WritingOptions) -> String {
        guard JSONSerialization.isValidJSONObject(foundation),
            let data = try? JSONSerialization.data(withJSONObject: foundation, options: options)
        else { return "" }
        return String(decoding: data, as: UTF8.self)
    }

    var displayText: String {
        switch self {
        case .null: return "null"
        case .bool(let value): return value ? "true" : "false"
        case .int(let value): return String(value)
        case .uint(let value): return String(value)
        case .double(let value): return String(value)
        case .string(let value): return value
        case .array, .object: return prettyText
        }
    }

    var isContainer: Bool {
        switch self {
        case .array, .object: return true
        default: return false
        }
    }

    var typeName: String {
        switch self {
        case .null: return "null"
        case .bool: return "bool"
        case .int, .uint: return "int"
        case .double: return "number"
        case .string: return "string"
        case .array: return "array"
        case .object: return "object"
        }
    }

    func contains(_ needle: String) -> Bool {
        switch self {
        case .string(let text): return text.range(of: needle, options: .caseInsensitive) != nil
        case .array(let items): return items.contains { $0.contains(needle) }
        case .object(let map):
            return map.contains {
                $0.key.range(of: needle, options: .caseInsensitive) != nil || $0.value.contains(needle)
            }
        default: return displayText.range(of: needle, options: .caseInsensitive) != nil
        }
    }
}

extension EventValue: ExpressibleByStringLiteral, ExpressibleByIntegerLiteral, ExpressibleByFloatLiteral,
    ExpressibleByBooleanLiteral, ExpressibleByNilLiteral, ExpressibleByArrayLiteral,
    ExpressibleByDictionaryLiteral
{
    init(stringLiteral value: String) { self = .string(value) }
    init(integerLiteral value: Int64) { self = .int(value) }
    init(floatLiteral value: Double) { self = .double(value) }
    init(booleanLiteral value: Bool) { self = .bool(value) }
    init(nilLiteral: ()) { self = .null }
    init(arrayLiteral elements: EventValue...) { self = .array(elements) }
    init(dictionaryLiteral elements: (String, EventValue)...) {
        self = .object(Dictionary(elements, uniquingKeysWith: { _, last in last }))
    }
}
