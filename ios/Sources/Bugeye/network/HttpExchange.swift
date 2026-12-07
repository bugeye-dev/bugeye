import Foundation

enum PayloadState: Equatable {
    case absent
    case captured(text: String, bytes: Int)
    case tooLarge(bytes: Int)
    case notReadable(reason: String)
    /// `reason` is `encoded: <name>` when the bytes are still content-encoded.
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
        case .binary(let bytes, _, _): return notKeptNote ?? "Binary, \(bytes) bytes"
        }
    }

    /// "Image, 340.0 KB (not kept)" for a media body kept as its size only.
    var notKeptNote: String? {
        guard case .binary(let bytes, _, let reason?) = self, reason.hasPrefix("not kept: ") else { return nil }
        let kind = reason.dropFirst("not kept: ".count).prefix { $0 != "/" }
        guard let first = kind.first else { return nil }
        return "\(first.uppercased())\(kind.dropFirst()), \(HttpExchange.formatBytes(bytes)) (not kept)"
    }

    var capturedText: String? {
        if case .captured(let text, _) = self { return text }
        return nil
    }

    var binaryData: Data? {
        if case .binary(_, let base64?, _) = self { return Data(base64Encoded: base64) }
        return nil
    }

    var isStillEncoded: Bool {
        if case .binary(_, _, let reason?) = self { return reason.hasPrefix("encoded") }
        return false
    }

    var heldBytes: Int {
        switch self {
        case .captured(let text, _): return text.utf8.count
        case .binary(_, let base64, _): return base64?.utf8.count ?? 0
        case .absent, .tooLarge, .notReadable: return 0
        }
    }
}

struct HeaderPair: Equatable {
    var name: String
    var value: String

    static func pairs(from fields: [String: String]) -> [HeaderPair] {
        fields.map { HeaderPair(name: $0.key, value: $0.value) }.sorted(by: nameOrder)
    }

    // Foundation joins repeated headers with commas, so Set-Cookie is split back.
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

    // A new cookie starts at a comma followed by `name=`, not at the comma in `Expires`.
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
    func firstValue(of name: String) -> String? {
        first { $0.name.caseInsensitiveCompare(name) == .orderedSame }?.value
    }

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
    var requestHeaders: [HeaderPair]
    let requestBody: PayloadState
    var startedAt: Date

    var state: State = .inFlight
    var statusCode: Int?
    var responseHeaders: [HeaderPair] = []
    var reasonPhrase: String?
    var responseBody: PayloadState = .absent
    var responseBytes: Int = 0
    var durationMs: Int?
    var timeToHeadersMs: Int?
    var errorDescription: String?
    var mockRuleName: String?
    var mockRuleId: UUID?
    var mockReachedNetwork = false
    var injectedLatencyMs: Int = 0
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

    /// What made the client follow up, for a hop: a redirect or an auth retry.
    var hopLabel: String? {
        guard isRedirectHop else { return nil }
        guard let code = statusCode else { return "Retry" }
        switch code {
        case 300..<400: return "Redirect \(code)"
        case 401: return "Auth retry \(code)"
        case 407: return "Proxy auth \(code)"
        default: return "Retry \(code)"
        }
    }

    func requestHeader(_ name: String) -> String? { requestHeaders.firstValue(of: name) }

    func responseHeader(_ name: String) -> String? { responseHeaders.firstValue(of: name) }

    var authTag: String {
        guard let value = requestHeader("Authorization"), !value.isEmpty else { return "None" }
        if value.hasPrefix("Bearer ") { return "Bearer" }
        if value.hasPrefix("Basic ") { return "Basic" }
        return "Token"
    }

    var statusText: String {
        if let code = statusCode { return String(code) }
        switch state {
        case .inFlight: return "···"
        case .failed: return "ERR"
        case .completed: return "—"
        }
    }

    /// 2xx succeeded, 3xx and unfinished calls are muted, 4xx warns, 5xx and transport failures are errors.
    var statusTone: StatusTone {
        if errorDescription != nil { return .error }
        guard let code = statusCode else { return state == .failed ? .error : .muted }
        switch code {
        case 200...299: return .success
        case 400...499: return .warning
        case 500...: return .error
        default: return .muted
        }
    }

    func matches(query: String) -> Bool {
        let needle = query.trimmingCharacters(in: .whitespaces)
        guard !needle.isEmpty else { return true }
        let haystacks = [method, url, statusText, authTag, mockRuleName ?? ""]
        return haystacks.contains { $0.range(of: needle, options: .caseInsensitive) != nil }
    }

    static func formatBytes(_ bytes: Int) -> String {
        formatSize(bytes)
    }
}

enum StatusTone: Equatable {
    case success, muted, warning, error
}
