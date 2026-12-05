import Foundation

enum PayloadState: Equatable {
    case absent
    case captured(text: String, bytes: Int)
    case tooLarge(bytes: Int)
    case notReadable(reason: String)
    /// Not text. `base64` holds the bytes when they were kept; the size is always known.
    /// `reason` is `encoded: <name>` when the bytes are still content-encoded (`zstd`, ...).
    case binary(bytes: Int, base64: String?, reason: String? = nil)

    var byteCount: Int {
        switch self {
        case .absent: return 0
        case .captured(_, let bytes): return bytes
        case .tooLarge(let bytes): return bytes
        case .notReadable: return 0
        case .binary(let bytes, _, _): return bytes
        }
    }

    var summary: String {
        switch self {
        case .absent: return "No body"
        case .captured(_, let bytes): return HttpExchange.formatBytes(bytes)
        case .tooLarge(let bytes): return "Too large to display (\(HttpExchange.formatBytes(bytes)))"
        case .notReadable(let reason): return "Not captured: \(reason)"
        case .binary(let bytes, _, _): return "Binary, \(bytes) bytes"
        }
    }

    var capturedText: String? {
        if case .captured(let text, _) = self { return text }
        return nil
    }

    /// The bytes of a binary body that was kept, decoded from its base64.
    var binaryData: Data? {
        if case .binary(_, let base64?, _) = self { return Data(base64Encoded: base64) }
        return nil
    }

    /// Bytes of text or base64 this state keeps in memory; what the traffic log budgets against.
    var heldBytes: Int {
        switch self {
        case .captured(let text, _): return text.utf8.count
        case .binary(_, let base64, _): return base64?.utf8.count ?? 0
        case .absent, .tooLarge, .notReadable: return 0
        }
    }
}

/// One header as sent or received: names keep their case, order and repeats are the caller's.
struct HeaderPair: Equatable {
    var name: String
    var value: String

    /// Pairs from a header dictionary. A dictionary has no order, so the pairs are sorted by name
    /// (ignoring case) to stay stable from run to run.
    static func pairs(from fields: [String: String]) -> [HeaderPair] {
        fields.map { HeaderPair(name: $0.key, value: $0.value) }.sorted(by: nameOrder)
    }

    /// Pairs from `HTTPURLResponse.allHeaderFields`. Foundation folds repeated headers into one
    /// `, `-joined value; that value is kept, except `Set-Cookie`, which is split back into one
    /// pair per cookie because its commas are not list separators.
    static func pairs(fromResponseFields fields: [AnyHashable: Any]) -> [HeaderPair] {
        var result: [HeaderPair] = []
        for (key, value) in fields {
            let name = "\(key)"
            let text = "\(value)"
            if name.caseInsensitiveCompare("Set-Cookie") == .orderedSame {
                result += splitSetCookies(text).map { HeaderPair(name: name, value: $0) }
            } else {
                result.append(HeaderPair(name: name, value: text))
            }
        }
        // A stable sort: the cookies of one name keep their order.
        return result.enumerated().sorted { lhs, rhs in
            if nameOrder(lhs.element, rhs.element) { return true }
            if nameOrder(rhs.element, lhs.element) { return false }
            return lhs.offset < rhs.offset
        }.map(\.element)
    }

    private static func nameOrder(_ lhs: HeaderPair, _ rhs: HeaderPair) -> Bool {
        let (left, right) = (lhs.name.lowercased(), rhs.name.lowercased())
        return left == right ? lhs.name < rhs.name : left < right
    }

    /// Splits a folded `Set-Cookie` value. The comma that starts a new cookie is followed by
    /// `name=`, unlike the comma inside an `Expires` date.
    static func splitSetCookies(_ value: String) -> [String] {
        guard let boundary = try? NSRegularExpression(pattern: #",\s*(?=[^;,=\s]+=)"#) else { return [value] }
        var result: [String] = []
        var cursor = value.startIndex
        for match in boundary.matches(in: value, range: NSRange(value.startIndex..., in: value)) {
            guard let range = Range(match.range, in: value) else { continue }
            result.append(String(value[cursor..<range.lowerBound]))
            cursor = range.upperBound
        }
        result.append(String(value[cursor...]))
        return result
    }
}

extension Sequence where Element == HeaderPair {
    /// The first value of the header `name`, ignoring case.
    func firstValue(of name: String) -> String? {
        first { $0.name.caseInsensitiveCompare(name) == .orderedSame }?.value
    }

    /// Every value of the header `name`, ignoring case, in order.
    func values(of name: String) -> [String] {
        filter { $0.name.caseInsensitiveCompare(name) == .orderedSame }.map(\.value)
    }
}

struct HttpExchange: Identifiable {
    enum State: Equatable {
        case inFlight
        case completed
        case failed
    }

    let id: UUID
    let method: String
    let url: String
    let host: String
    let path: String
    /// The request headers as the app set them. Foundation hands them over as a dictionary, so the
    /// order is by name rather than wire order.
    var requestHeaders: [HeaderPair]
    let requestBody: PayloadState
    let startedAt: Date

    var state: State = .inFlight
    var statusCode: Int?
    /// The response headers, repeats kept (`Set-Cookie` one pair per cookie).
    var responseHeaders: [HeaderPair] = []
    /// The reason phrase of the status line, when known.
    var reasonPhrase: String?
    var responseBody: PayloadState = .absent
    var responseBytes: Int = 0
    /// Total time, from the start until the response finished or failed.
    var durationMs: Int?
    /// Time from the start until the response headers arrived. Nil when no response came.
    var timeToHeadersMs: Int?
    var errorDescription: String?
    /// Name of the mock rule that served/failed/delayed this call; nil for untouched traffic.
    var mockRuleName: String?
    /// Id of that rule, so the call can open it for editing (names are not unique).
    var mockRuleId: UUID?
    /// True when the matching rule only delayed the call (pass-through), so it still hit the network.
    var mockReachedNetwork = false
    var injectedLatencyMs: Int = 0
    /// A 3xx hop recorded on the way to the final response. It carries the ORIGINAL request, so it
    /// would otherwise pair with the final row as a false duplicate/burst.
    var isRedirectHop = false

    init(id: UUID = UUID(), request: URLRequest, requestBody: PayloadState, startedAt: Date = Date()) {
        self.id = id
        self.method = request.httpMethod?.uppercased() ?? "GET"
        let requestURL = request.url
        self.url = requestURL?.absoluteString ?? "—"
        self.host = requestURL?.host ?? "—"
        var fullPath = requestURL?.path ?? ""
        if let query = requestURL?.query, !query.isEmpty { fullPath += "?\(query)" }
        self.path = fullPath.isEmpty ? "/" : fullPath
        self.requestHeaders = HeaderPair.pairs(from: request.allHTTPHeaderFields ?? [:])
        self.requestBody = requestBody
        self.startedAt = startedAt
    }

    var isMocked: Bool { mockRuleName != nil }

    /// The first value of the request header `name`, ignoring case.
    func requestHeader(_ name: String) -> String? { requestHeaders.firstValue(of: name) }

    /// The first value of the response header `name`, ignoring case.
    func responseHeader(_ name: String) -> String? { responseHeaders.firstValue(of: name) }

    /// Derived from the Authorization header attached before the session saw
    /// the request — the tag shows the capture point sits after auth.
    var authTag: String {
        guard let value = requestHeader("Authorization"), !value.isEmpty else { return "None" }
        if value.hasPrefix("Bearer ") { return "Bearer" }
        if value.hasPrefix("Basic ") { return "Basic" }
        return "Token"
    }

    var statusText: String {
        if let code = statusCode { return String(code) }
        switch state {
        case .inFlight: return "…"
        case .failed: return "ERR"
        case .completed: return "—"
        }
    }

    func matches(query: String) -> Bool {
        let needle = query.trimmingCharacters(in: .whitespaces)
        guard !needle.isEmpty else { return true }
        let haystacks = [method, url, statusText, authTag, mockRuleName ?? ""]
        return haystacks.contains { $0.range(of: needle, options: .caseInsensitive) != nil }
    }

    static func formatBytes(_ bytes: Int) -> String {
        ByteCountFormatter.string(fromByteCount: Int64(bytes), countStyle: .binary)
    }
}
