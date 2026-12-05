import Foundation

/// One name with an optional value: a query or header condition. An absent value means any value.
struct MockCondition: Equatable, Codable {
    var name: String
    var value: String?

    private enum Keys: String, CodingKey { case name, value }

    init(name: String, value: String? = nil) {
        self.name = name
        self.value = value
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: Keys.self)
        name = try c.decode(String.self, forKey: .name)
        guard !name.isEmpty else {
            throw DecodingError.dataCorruptedError(forKey: .name, in: c, debugDescription: "empty name")
        }
        value = try c.decodeIfPresent(String.self, forKey: .value)
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: Keys.self)
        try c.encode(name, forKey: .name)
        try c.encodeIfPresent(value, forKey: .value)
    }
}

/// One response header: spec `{name, value}`.
struct MockHeader: Equatable, Codable {
    var name: String
    var value: String
}

/// How a rule's URL value is compared with the full request URL.
enum MockMatchType: String, CaseIterable, Identifiable {
    case contains, exact, prefix, regex
    var id: String { rawValue }
    var label: String {
        switch self {
        case .contains: return "Contains"
        case .exact: return "Exact"
        case .prefix: return "Prefix"
        case .regex: return "Regex"
        }
    }
}

/// The failure a `fail` action produces, by the spec's names.
enum MockFailure: String, CaseIterable, Identifiable {
    case timeout, offline, connectionLost, cannotConnect, dnsFailure, tls, cancelled, custom
    var id: String { rawValue }

    var label: String {
        switch self {
        case .timeout: return "Timeout"
        case .offline: return "Offline"
        case .connectionLost: return "Connection lost"
        case .cannotConnect: return "Cannot connect"
        case .dnsFailure: return "DNS failure"
        case .tls: return "TLS failure"
        case .cancelled: return "Cancelled"
        case .custom: return "Custom message"
        }
    }

    /// The `URLError` code from the spec table.
    var code: URLError.Code {
        switch self {
        case .timeout: return .timedOut
        case .offline: return .notConnectedToInternet
        case .connectionLost: return .networkConnectionLost
        case .cannotConnect: return .cannotConnectToHost
        case .dnsFailure: return .cannotFindHost
        case .tls: return .secureConnectionFailed
        case .cancelled: return .cancelled
        case .custom: return .unknown
        }
    }

    /// The error the app sees. `message`, when given, overrides `localizedDescription`.
    func urlError(message: String?) -> URLError {
        guard let message, !message.isEmpty else { return URLError(code) }
        return URLError(code, userInfo: [NSLocalizedDescriptionKey: message])
    }
}

/// How a mock response body string is turned into bytes.
enum MockBodyEncoding: String {
    case utf8, base64

    /// Whether `body` can be turned into bytes under this encoding. Line breaks and spaces inside
    /// base64 are tolerated (the editor and exported files may wrap it); anything else must be base64.
    func accepts(_ body: String) -> Bool {
        switch self {
        case .utf8: return true
        case .base64: return Self.bytes(base64: body) != nil
        }
    }

    /// The bytes of a base64 `text`, or nil when it is not valid base64.
    static func bytes(base64 text: String) -> Data? {
        let compact = String(text.unicodeScalars.filter { !CharacterSet.whitespacesAndNewlines.contains($0) })
        return Data(base64Encoded: compact)
    }
}

/// Compiles a rule's regular expression once and keeps it, so matching a request costs no
/// compilation. Copies of a rule share it; a changed pattern or option set compiles again.
///
/// A pattern can come from an imported file, so matching is bounded: a pattern over
/// `maxPatternLength` characters is invalid, and a match that runs past `matchBudget` is "no match"
/// and marks the pattern too slow, so later requests skip it without trying again.
final class MockRegexCache: Equatable {
    static let maxPatternLength = 1_000
    /// Longest one match may run, per rule per request.
    static let matchBudget: TimeInterval = 0.05

    private let lock = NSLock()
    private var pattern: String?
    private var options: NSRegularExpression.Options = []
    private var compiled: NSRegularExpression?
    private var tooSlow = false

    /// nil when `pattern` is not a valid regular expression (or is longer than `maxPatternLength`).
    func regex(for pattern: String, options: NSRegularExpression.Options) -> NSRegularExpression? {
        lock.lock()
        defer { lock.unlock() }
        return compile(pattern, options)
    }

    /// True once a match with this pattern ran out of time. A different pattern or option set starts fresh.
    func isTooSlow(for pattern: String, options: NSRegularExpression.Options) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        _ = compile(pattern, options)
        return tooSlow
    }

    /// Whether `text` contains a match. Invalid, over-long and too-slow patterns never match, and a
    /// match that runs past the time budget ends as "no match" and marks the pattern too slow.
    func containsMatch(in text: String, pattern: String, options: NSRegularExpression.Options) -> Bool {
        lock.lock()
        let regex = compile(pattern, options)
        let skip = tooSlow
        lock.unlock()
        guard let regex, !skip else { return false }

        let deadline = DispatchTime.now().uptimeNanoseconds + UInt64(Self.matchBudget * 1_000_000_000)
        var found = false
        var timedOut = false
        regex.enumerateMatches(in: text, options: [.reportProgress], range: NSRange(location: 0, length: (text as NSString).length)) { result, _, stop in
            if result != nil {
                found = true
                stop.pointee = true
            } else if DispatchTime.now().uptimeNanoseconds >= deadline {
                timedOut = true
                stop.pointee = true
            }
        }
        if timedOut && !found {
            lock.lock()
            if self.pattern == pattern && self.options == options { tooSlow = true }
            lock.unlock()
            return false
        }
        return found
    }

    /// Caller holds the lock.
    private func compile(_ pattern: String, _ options: NSRegularExpression.Options) -> NSRegularExpression? {
        if self.pattern != pattern || self.options != options {
            self.pattern = pattern
            self.options = options
            tooSlow = false
            compiled = pattern.count > Self.maxPatternLength ? nil : try? NSRegularExpression(pattern: pattern, options: options)
        }
        return compiled
    }

    static func == (lhs: MockRegexCache, rhs: MockRegexCache) -> Bool { true }
}

/// A mock rule, shaped like spec v1 `mock-rules`. The on-disk form is the spec JSON.
struct MockRule: Identifiable, Equatable {
    struct URLMatch: Equatable {
        var type: MockMatchType = .contains
        var value: String
        var caseSensitive = false
        fileprivate let regexCache = MockRegexCache()

        init(type: MockMatchType = .contains, value: String, caseSensitive: Bool = false) {
            self.type = type
            self.value = value
            self.caseSensitive = caseSensitive
        }
    }

    /// The longest delay a rule can ask for; longer values are clamped.
    static let maxDelayMs = 60_000

    struct Match: Equatable {
        /// Uppercase HTTP method; nil matches any method.
        var method: String?
        var url: URLMatch
        var query: [MockCondition] = []
        var headers: [MockCondition] = []
    }

    enum Action: Equatable {
        /// Serve a canned response. Only the listed headers are sent: there is no implicit Content-Type.
        case respond(status: Int, headers: [MockHeader], body: String, bodyEncoding: MockBodyEncoding = .utf8)
        /// Fail the call with a `URLError`.
        case fail(error: MockFailure, message: String? = nil)
        /// Let the call through unchanged (useful with `delayMs` for slow-network simulation).
        case passthrough

        var summary: String {
            switch self {
            case .respond(let status, _, _, _): return "Mock \(status)"
            case .fail(let error, let message):
                if let message, !message.isEmpty { return "Fail: \(message)" }
                return "Fail: \(error.label)"
            case .passthrough: return "Pass through"
            }
        }
    }

    // IDs attach to persisted data, so they must be unique across everything the data
    // outlives: UUIDs, never a per-launch counter.
    var id: UUID = UUID()
    var name: String
    var enabled: Bool = true
    var match: Match
    var action: Action
    /// Delay applied before serving, failing or passing through.
    var delayMs: Int = 0

    /// A rule with the common shape: URL contains `pattern`, optional method.
    init(id: UUID = UUID(), name: String, enabled: Bool = true, method: String? = nil,
         url: URLMatch, query: [MockCondition] = [], headers: [MockCondition] = [],
         action: Action, delayMs: Int = 0) {
        self.id = id
        self.name = name
        self.enabled = enabled
        self.match = Match(method: method, url: url, query: query, headers: headers)
        self.action = action
        self.delayMs = delayMs
    }

    /// "Mock this call": a new rule that replays the captured call: same method, the real status,
    /// content type and response body, ready to tweak. The URL is matched by prefix on scheme,
    /// host and path, so the query (paging, cache-busting params) may differ. A call on `/` or an
    /// empty path would make that prefix match every call on the host, so it is matched exactly,
    /// on its full URL.
    static func prefilled(from transaction: HttpExchange) -> MockRule {
        let contentType = transaction.responseHeader("Content-Type")
        let path = transaction.path.components(separatedBy: "?").first ?? transaction.path
        let withoutQuery = String(transaction.url.prefix { $0 != "?" && $0 != "#" })
        let isRoot = path.isEmpty || path == "/"
        return MockRule(name: "Mock \(path.prefix(40))",
                        method: transaction.method,
                        url: isRoot ? URLMatch(type: .exact, value: transaction.url)
                                    : URLMatch(type: .prefix, value: withoutQuery),
                        action: .respond(status: transaction.statusCode ?? 200,
                                         headers: [MockHeader(name: "Content-Type", value: contentType ?? "application/json")],
                                         body: transaction.responseBody.capturedText ?? transaction.responseBody.binaryData?.base64EncodedString() ?? "",
                                         bodyEncoding: transaction.responseBody.binaryData == nil ? .utf8 : .base64))
    }

    var outcomeSummary: String { action.summary }

    /// True when this rule's regex ran out of time while matching a request: it is ignored for the rest of the run.
    var isRegexTooSlow: Bool {
        guard match.url.type == .regex else { return false }
        return match.url.regexCache.isTooSlow(for: match.url.value, options: match.url.caseSensitive ? [] : [.caseInsensitive])
    }

    // MARK: - Masking

    /// The rule as a masked export carries it: a `respond` body goes through ``Redactor/maskBody(_:contentType:)``
    /// by the rule's own Content-Type, and the values of sensitive headers (`respond.headers` and
    /// `match.headers`) become the mask. The rule on the device is never changed.
    func masked() -> MockRule {
        var copy = self
        copy.match.headers = match.headers.map { condition in
            guard let value = condition.value else { return condition }
            return MockCondition(name: condition.name, value: Redactor.maskHeaderValue(name: condition.name, value: value))
        }
        copy.match.query = match.query.map { condition in
            guard condition.value != nil, Redactor.isSensitiveName(condition.name) else { return condition }
            return MockCondition(name: condition.name, value: Redactor.mask)
        }
        let lowerURL = match.url.value.lowercased()
        if lowerURL.hasPrefix("http://") || lowerURL.hasPrefix("https://") {
            copy.match.url.value = Redactor.maskURL(match.url.value)
        }
        if case .respond(let status, let headers, let body, let encoding) = action {
            let contentType = headers.first { $0.name.caseInsensitiveCompare("Content-Type") == .orderedSame }?.value
            let maskedHeaders = headers.map { header in
                MockHeader(name: header.name, value: Redactor.maskHeaderValue(name: header.name, value: header.value))
            }
            copy.action = .respond(status: status, headers: maskedHeaders,
                                   body: Self.maskedBody(body, encoding: encoding, contentType: contentType),
                                   bodyEncoding: encoding)
        }
        return copy
    }

    /// A base64 body that holds text is masked as text and written back as base64; one that holds
    /// other bytes has no keys to mask and stays as it is.
    private static func maskedBody(_ body: String, encoding: MockBodyEncoding, contentType: String?) -> String {
        switch encoding {
        case .utf8:
            return Redactor.maskBody(body, contentType: contentType)
        case .base64:
            guard let data = MockBodyEncoding.bytes(base64: body), let text = String(data: data, encoding: .utf8) else { return body }
            let masked = Redactor.maskBody(text, contentType: contentType)
            return masked == text ? body : Data(masked.utf8).base64EncodedString()
        }
    }

    // MARK: - Matching

    /// Whether this rule applies to the request. Disabled rules never match. `headers` are the
    /// request's header fields.
    func matches(method requestMethod: String, url: String, headers requestHeaders: [HeaderPair] = []) -> Bool {
        guard enabled else { return false }
        if let method = match.method, !method.isEmpty, method.uppercased() != requestMethod.uppercased() { return false }
        guard urlMatches(url) else { return false }
        if !match.query.isEmpty {
            let items = Self.queryItems(of: url)
            for condition in match.query where !items.contains(where: {
                $0.name == condition.name && (condition.value == nil || $0.value == condition.value)
            }) { return false }
        }
        for condition in match.headers {
            let found = requestHeaders.contains { $0.name.caseInsensitiveCompare(condition.name) == .orderedSame
                && (condition.value == nil || $0.value == condition.value) }
            if !found { return false }
        }
        return true
    }

    private func urlMatches(_ url: String) -> Bool {
        let rule = match.url
        guard !rule.value.isEmpty else { return false }
        var options: String.CompareOptions = [.literal]
        if !rule.caseSensitive { options.insert(.caseInsensitive) }
        switch rule.type {
        case .contains:
            return url.range(of: rule.value, options: options) != nil
        case .exact:
            return url.compare(rule.value, options: options) == .orderedSame
        case .prefix:
            return url.range(of: rule.value, options: options.union(.anchored)) != nil
        case .regex:
            let flags: NSRegularExpression.Options = rule.caseSensitive ? [] : [.caseInsensitive]
            return rule.regexCache.containsMatch(in: url, pattern: rule.value, options: flags)
        }
    }

    /// The URL's query as percent-decoded name/value pairs, in order, repeats kept.
    static func queryItems(of url: String) -> [(name: String, value: String)] {
        // A `?` after the `#` belongs to the fragment, not to a query.
        let beforeFragment = url.split(separator: "#", maxSplits: 1, omittingEmptySubsequences: false).first ?? ""
        guard let mark = beforeFragment.firstIndex(of: "?") else { return [] }
        let query = beforeFragment[beforeFragment.index(after: mark)...]
        return query.split(separator: "&", omittingEmptySubsequences: true).map { pair in
            let parts = pair.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)
            let name = String(parts[0])
            let value = parts.count > 1 ? String(parts[1]) : ""
            return (name.removingPercentEncoding ?? name, value.removingPercentEncoding ?? value)
        }
    }
}

// MARK: - Spec v1 coding

extension MockRule.Action: Codable {
    private enum Keys: String, CodingKey { case type, status, headers, body, bodyEncoding, error, message }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: Keys.self)
        let actionType = try c.decode(String.self, forKey: .type)
        switch actionType {
        case "respond":
            let status = try c.decode(Int.self, forKey: .status)
            guard (100...599).contains(status) else {
                throw DecodingError.dataCorruptedError(forKey: .status, in: c, debugDescription: "status out of range")
            }
            let encodingName = try c.decodeIfPresent(String.self, forKey: .bodyEncoding)
            guard let encoding = encodingName.map({ MockBodyEncoding(rawValue: $0) }) ?? .some(.utf8) else {
                throw UnknownContentError(field: "bodyEncoding", value: encodingName ?? "")
            }
            let body = try c.decode(String.self, forKey: .body)
            guard encoding.accepts(body) else {
                throw DecodingError.dataCorruptedError(forKey: .body, in: c, debugDescription: "body is not valid base64")
            }
            self = .respond(status: status,
                            headers: try c.decode([MockHeader].self, forKey: .headers),
                            body: body,
                            bodyEncoding: encoding)
        case "fail":
            let errorName = try c.decode(String.self, forKey: .error)
            guard let error = MockFailure(rawValue: errorName) else {
                throw UnknownContentError(field: "error", value: errorName)
            }
            let message = try c.decodeIfPresent(String.self, forKey: .message)
            if error == .custom, message == nil {
                throw DecodingError.keyNotFound(Keys.message, .init(codingPath: c.codingPath, debugDescription: "custom needs a message"))
            }
            self = .fail(error: error, message: message)
        case "passthrough":
            self = .passthrough
        default:
            throw UnknownContentError(field: "type", value: actionType)
        }
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: Keys.self)
        switch self {
        case .respond(let status, let headers, let body, let encoding):
            try c.encode("respond", forKey: .type)
            try c.encode(status, forKey: .status)
            try c.encode(headers, forKey: .headers)
            try c.encode(body, forKey: .body)
            if encoding != .utf8 { try c.encode(encoding.rawValue, forKey: .bodyEncoding) }
        case .fail(let error, let message):
            try c.encode("fail", forKey: .type)
            try c.encode(error.rawValue, forKey: .error)
            try c.encodeIfPresent(message, forKey: .message)
        case .passthrough:
            try c.encode("passthrough", forKey: .type)
        }
    }
}

extension MockRule: Codable {
    private enum Keys: String, CodingKey { case id, name, enabled, match, action, delayMs }
    private enum MatchKeys: String, CodingKey { case method, url, query, headers }
    private enum URLKeys: String, CodingKey { case type, value, caseSensitive }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: Keys.self)
        let m = try c.nestedContainer(keyedBy: MatchKeys.self, forKey: .match)
        let u = try m.nestedContainer(keyedBy: URLKeys.self, forKey: .url)
        let method = try m.decodeIfPresent(String.self, forKey: .method)
        if let method, method.isEmpty || method.contains(where: { !("A"..."Z").contains($0) }) {
            throw DecodingError.dataCorruptedError(forKey: .method, in: m, debugDescription: "method must be uppercase letters")
        }
        let typeName = try u.decode(String.self, forKey: .type)
        guard let type = MockMatchType(rawValue: typeName) else {
            throw UnknownContentError(field: "match.url.type", value: typeName)
        }
        let rawDelay = try c.decodeIfPresent(Int.self, forKey: .delayMs) ?? 0
        guard rawDelay >= 0 else {
            throw DecodingError.dataCorruptedError(forKey: .delayMs, in: c, debugDescription: "negative delay")
        }
        let delay = min(rawDelay, Self.maxDelayMs)
        self.init(id: try c.decodeUUID(forKey: .id),
                  name: try c.decode(String.self, forKey: .name),
                  enabled: try c.decodeIfPresent(Bool.self, forKey: .enabled) ?? true,
                  method: method,
                  url: URLMatch(type: type,
                                value: try u.decode(String.self, forKey: .value),
                                caseSensitive: try u.decodeIfPresent(Bool.self, forKey: .caseSensitive) ?? false),
                  query: try m.decodeIfPresent([MockCondition].self, forKey: .query) ?? [],
                  headers: try m.decodeIfPresent([MockCondition].self, forKey: .headers) ?? [],
                  action: try c.decode(Action.self, forKey: .action),
                  delayMs: delay)
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: Keys.self)
        try c.encode(SpecJSON.string(id), forKey: .id)
        try c.encode(name, forKey: .name)
        try c.encode(enabled, forKey: .enabled)
        var m = c.nestedContainer(keyedBy: MatchKeys.self, forKey: .match)
        if let method = match.method, !method.isEmpty { try m.encode(method.uppercased(), forKey: .method) }
        var u = m.nestedContainer(keyedBy: URLKeys.self, forKey: .url)
        try u.encode(match.url.type.rawValue, forKey: .type)
        try u.encode(match.url.value, forKey: .value)
        if match.url.caseSensitive { try u.encode(true, forKey: .caseSensitive) }
        if !match.query.isEmpty { try m.encode(match.query, forKey: .query) }
        if !match.headers.isEmpty { try m.encode(match.headers, forKey: .headers) }
        try c.encode(action, forKey: .action)
        if delayMs != 0 { try c.encode(delayMs, forKey: .delayMs) }
    }
}

/// The `mock-rules.json` body.
struct MockRulesDocument: Codable, ReportsUnderstanding {
    var rules: [MockRule]
    /// False when a rule was skipped for an unknown type or enum value, or the file has an unknown key:
    /// the file is then read-only for the run.
    private(set) var isFullyUnderstood = true

    private enum Keys: String, CodingKey { case rules }

    init(rules: [MockRule]) { self.rules = rules }

    /// Bad rules are skipped; a missing or non-array `rules` fails the whole document.
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: Keys.self)
        let records = try c.decode([LossyRecord<MockRule>].self, forKey: .rules)
        rules = records.compactMap(\.value)
        isFullyUnderstood = records.allSatisfy(\.isUnderstood) && !decoder.hasUnknownKey(besides: ["rules"])
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: Keys.self)
        try c.encode(rules, forKey: .rules)
    }
}
