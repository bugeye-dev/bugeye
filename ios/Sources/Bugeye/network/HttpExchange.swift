import Foundation

enum PayloadState: Equatable {
    case absent
    case captured(text: String, bytes: Int)
    case tooLarge(bytes: Int)
    case notReadable(reason: String)
    /// Not text. `base64` holds the bytes when they were kept; the size is always known.
    case binary(bytes: Int, base64: String?)

    var byteCount: Int {
        switch self {
        case .absent: return 0
        case .captured(_, let bytes): return bytes
        case .tooLarge(let bytes): return bytes
        case .notReadable: return 0
        case .binary(let bytes, _): return bytes
        }
    }

    var summary: String {
        switch self {
        case .absent: return "No body"
        case .captured(_, let bytes): return HttpExchange.formatBytes(bytes)
        case .tooLarge(let bytes): return "Too large to display (\(HttpExchange.formatBytes(bytes)))"
        case .notReadable(let reason): return "Not captured: \(reason)"
        case .binary(let bytes, _): return "Binary, \(HttpExchange.formatBytes(bytes))"
        }
    }

    var capturedText: String? {
        if case .captured(let text, _) = self { return text }
        return nil
    }
}

/// One header as sent or received: names keep their case, order and repeats are the caller's.
struct HeaderPair: Equatable {
    var name: String
    var value: String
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
    let requestHeaders: [String: String]
    /// The request headers in the order sent, repeats kept, when the capture source knows them.
    /// Exports use it in place of `requestHeaders`.
    var orderedRequestHeaders: [HeaderPair]?
    let requestBody: PayloadState
    let startedAt: Date

    var state: State = .inFlight
    var statusCode: Int?
    var responseHeaders: [String: String] = [:]
    /// The response headers in the order received, repeats kept, when known.
    var orderedResponseHeaders: [HeaderPair]?
    /// The reason phrase of the status line, when known.
    var reasonPhrase: String?
    var responseBody: PayloadState = .absent
    var responseBytes: Int = 0
    var durationMs: Int?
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
        self.requestHeaders = request.allHTTPHeaderFields ?? [:]
        self.requestBody = requestBody
        self.startedAt = startedAt
    }

    var isMocked: Bool { mockRuleName != nil }

    /// Derived from the Authorization header attached before the session saw
    /// the request — the tag shows the capture point sits after auth.
    var authTag: String {
        guard let value = requestHeaders.first(where: { $0.key.caseInsensitiveCompare("Authorization") == .orderedSame })?.value,
              !value.isEmpty else { return "None" }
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
