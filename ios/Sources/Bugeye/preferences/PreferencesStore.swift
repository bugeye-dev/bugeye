import Combine
import Foundation

/// A stored value's type, as the Preferences tool shows and edits it.
enum PreferenceType: String {
    case string = "String"
    case bool = "Bool"
    case int = "Int"
    case double = "Double"
    case date = "Date"
    case data = "Data"
    case array = "Array"
    case dictionary = "Dictionary"

    var label: String { rawValue }

    var isEditable: Bool {
        switch self {
        case .string, .bool, .int, .double, .date: return true
        case .data, .array, .dictionary: return false
        }
    }

    init?(of value: Any) {
        switch value {
        case is String: self = .string
        case let number as NSNumber:
            if CFGetTypeID(number) == CFBooleanGetTypeID() {
                self = .bool
            } else {
                self = CFNumberIsFloatType(number) ? .double : .int
            }
        case is Date: self = .date
        case is Data: self = .data
        case is [Any]: self = .array
        case is [String: Any]: self = .dictionary
        default: return nil
        }
    }
}

struct PreferenceEntry: Identifiable, Equatable {
    /// Nil for the app's own domain, else the suite the host named.
    let suite: String?
    let key: String
    let type: PreferenceType
    /// The full value as text; for editable types, also what the editor starts from.
    let text: String
    /// One line for the collapsed row.
    let summary: String

    var id: String { (suite ?? "") + "\u{0}" + key }

    /// Suites show as `suite/key`, the way Android shows `file/key`.
    var title: String { suite.map { "\($0)/\(key)" } ?? key }

    var isSecret: Bool { PreferenceKeys.secretMarkers.contains { title.localizedCaseInsensitiveContains($0) } }
}

/// Which keys and suites the tool never lists.
enum PreferenceKeys {
    static let secretMarkers = ["token", "auth", "password", "session", "secret"]

    /// Keys Apple's frameworks write into the app's own domain.
    private static let systemPrefixes = [
        "Apple", "com.apple.", "AKLast", "PKKeychain", "PKLog", "INNext", "WebKit", "WebDatabaseDirectory", "MSV",
        "_UI", "UIKeyboard", "UITextInput", "AddingEmojiKeybordHandled", "CarCapabilities", "METAL_"
    ]

    /// Bugeye keeps its own values in `dev.bugeye` suites; older builds used `bugeye.` keys in the app's domain.
    static func isOwn(key: String) -> Bool { key.hasPrefix("bugeye.") || key.hasPrefix("dev.bugeye.") }

    static func isOwn(suite: String) -> Bool { suite == "dev.bugeye" || suite.hasPrefix("dev.bugeye.") }

    static func isSystem(key: String) -> Bool {
        if key.hasPrefix("NS"), key.dropFirst(2).first?.isUppercase == true { return true }
        return systemPrefixes.contains { key.hasPrefix($0) }
    }

    static func isShown(key: String) -> Bool { !isOwn(key: key) && !isSystem(key: key) }
}

/// One defaults domain the tool lists: the app's own, or a suite from `preferenceSuites`.
struct PreferenceDomain {
    /// Nil for the app's own domain.
    let suite: String?
    let name: String
    let defaults: UserDefaults

    static func app(bundleIdentifier: String? = Bundle.main.bundleIdentifier) -> PreferenceDomain? {
        bundleIdentifier.map { PreferenceDomain(suite: nil, name: $0, defaults: .standard) }
    }

    /// Nil for the global domain, the app's own identifier and Bugeye's suites.
    static func suite(_ name: String) -> PreferenceDomain? {
        guard !PreferenceKeys.isOwn(suite: name), let defaults = UserDefaults(suiteName: name) else { return nil }
        return PreferenceDomain(suite: name, name: name, defaults: defaults)
    }

    var values: [String: Any] {
        (defaults.persistentDomain(forName: name) ?? [:]).filter { PreferenceKeys.isShown(key: $0.key) }
    }
}

/// The app's defaults as the Preferences tool lists them, reloaded on every change in this process.
final class PreferencesStore: ObservableObject {
    @Published private(set) var entries: [PreferenceEntry] = []
    let domains: [PreferenceDomain]
    private var subscription: AnyCancellable?

    /// False when there is nothing to read: no bundle identifier and no suites.
    var isReadable: Bool { !domains.isEmpty }

    init(domains: [PreferenceDomain], observes: Bool = true) {
        self.domains = domains
        reload()
        guard observes else { return }
        subscription = NotificationCenter.default.publisher(for: UserDefaults.didChangeNotification)
            .throttle(for: .milliseconds(250), scheduler: DispatchQueue.main, latest: true)
            .sink { [weak self] _ in self?.reload() }
    }

    /// The app's own domain plus the suites in the config.
    static func app() -> PreferencesStore {
        var seen = Set<String>()
        let suites = BugeyeHub.config.preferenceSuites.filter { seen.insert($0).inserted }.compactMap(
            PreferenceDomain.suite)
        return PreferencesStore(domains: [PreferenceDomain.app()].compactMap { $0 } + suites)
    }

    func reload() {
        let next = domains.flatMap { domain in
            domain.values.compactMap { key, value in PreferenceFormat.entry(suite: domain.suite, key: key, value: value)
            }
        }
        .sorted { $0.title.lowercased() < $1.title.lowercased() }
        if next != entries { entries = next }
    }

    /// Writes the text back with the entry's type. Returns the error to show, or nil once saved.
    func save(_ entry: PreferenceEntry, input: String) -> String? {
        // Unchanged text would only round a date's fractional seconds away.
        guard input != entry.text else { return nil }
        guard let value = PreferenceFormat.parse(input, as: entry.type) else {
            return "Not a valid \(entry.type.label)"
        }
        defaults(of: entry)?.set(value, forKey: entry.key)
        reload()
        return nil
    }

    func delete(_ entry: PreferenceEntry) {
        defaults(of: entry)?.removeObject(forKey: entry.key)
        reload()
    }

    /// Removes every listed entry; keys the tool hides stay.
    func clearAll() {
        entries.forEach { defaults(of: $0)?.removeObject(forKey: $0.key) }
        reload()
    }

    private func defaults(of entry: PreferenceEntry) -> UserDefaults? {
        domains.first { $0.suite == entry.suite }?.defaults
    }
}

/// Turns stored values into text and edited text back into values.
enum PreferenceFormat {
    private static let dateFormatter = ISO8601DateFormatter()
    private static let fractionalDateFormatter: ISO8601DateFormatter = {
        let formatter = ISO8601DateFormatter()
        formatter.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return formatter
    }()

    static func entry(suite: String?, key: String, value: Any) -> PreferenceEntry? {
        guard let type = PreferenceType(of: value) else { return nil }
        let text = text(value, as: type)
        let summary: String
        switch type {
        case .data: summary = counted((value as? Data)?.count ?? 0, "byte")
        case .array: summary = counted((value as? [Any])?.count ?? 0, "item")
        case .dictionary: summary = counted((value as? [String: Any])?.count ?? 0, "key")
        default: summary = text
        }
        return PreferenceEntry(suite: suite, key: key, type: type, text: text, summary: summary)
    }

    static func text(_ value: Any, as type: PreferenceType) -> String {
        switch type {
        case .string: return value as? String ?? ""
        case .data: return dataText(value as? Data ?? Data())
        default: return pretty(value)
        }
    }

    /// Nil when the text is not a valid value of the type, or the type is read-only.
    static func parse(_ input: String, as type: PreferenceType) -> Any? {
        let trimmed = input.trimmingCharacters(in: .whitespacesAndNewlines)
        switch type {
        case .string: return input
        case .bool: return ["true": true, "false": false][trimmed.lowercased()]
        case .int: return Int(trimmed)
        case .double: return Double(trimmed)
        case .date: return dateFormatter.date(from: trimmed) ?? fractionalDateFormatter.date(from: trimmed)
        case .data, .array, .dictionary: return nil
        }
    }

    /// JSON pretty-printed, anything else as its first bytes in hex.
    static func dataText(_ data: Data) -> String {
        if let json = try? JSONSerialization.jsonObject(with: data), json is [Any] || json is [String: Any] {
            return pretty(json)
        }
        let preview = data.prefix(32).map { String(format: "%02x", $0) }.joined(separator: " ")
        return preview + (data.count > 32 ? " …" : "")
    }

    /// JSON-like text with sorted keys, two-space indents and ISO 8601 dates.
    static func pretty(_ value: Any, indent: String = "") -> String {
        let inner = indent + "  "
        switch value {
        case let string as String: return quoted(string)
        case let number as NSNumber:
            if CFGetTypeID(number) == CFBooleanGetTypeID() { return number.boolValue ? "true" : "false" }
            return CFNumberIsFloatType(number) ? "\(number.doubleValue)" : number.stringValue
        case let date as Date: return dateFormatter.string(from: date)
        case let data as Data: return "<\(counted(data.count, "byte"))>"
        case let array as [Any]:
            guard !array.isEmpty else { return "[]" }
            let items = array.map { inner + pretty($0, indent: inner) }
            return "[\n" + items.joined(separator: ",\n") + "\n" + indent + "]"
        case let dictionary as [String: Any]:
            guard !dictionary.isEmpty else { return "{}" }
            let items = dictionary.keys.sorted().map {
                inner + quoted($0) + ": " + pretty(dictionary[$0]!, indent: inner)
            }
            return "{\n" + items.joined(separator: ",\n") + "\n" + indent + "}"
        case is NSNull: return "null"
        default: return String(describing: value)
        }
    }

    private static func quoted(_ string: String) -> String {
        let escaped = string.replacingOccurrences(of: "\\", with: "\\\\").replacingOccurrences(of: "\"", with: "\\\"")
            .replacingOccurrences(of: "\n", with: "\\n")
        return "\"" + escaped + "\""
    }
}
