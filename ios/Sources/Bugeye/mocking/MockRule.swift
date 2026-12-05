import Foundation

struct MockRule: Identifiable, Codable, Equatable {
    /// Swift synthesises Codable for enums with associated values (discriminated encoding).
    enum Action: Codable, Equatable {
        /// Serve a canned response instead of hitting the network.
        case mock(statusCode: Int, contentType: String, body: String)
        /// Fail the call with a connection-lost error (message: `failureMessage`).
        case fail
        /// Let the call through unchanged (useful with `latencyMs` for slow-network simulation).
        case passthrough

        var summary: String {
            switch self {
            case .mock(let statusCode, _, _): return "Mock \(statusCode)"
            case .fail: return "Fail"
            case .passthrough: return "Pass through"
            }
        }
    }

    // IDs attach to persisted data, so they must be unique across everything the data
    // outlives — UUIDs, never a per-launch counter.
    var id: UUID = UUID()
    var name: String
    var enabled: Bool = true
    /// HTTP method to match; nil matches any method.
    var method: String?
    /// Substring (case-insensitive) or regular expression matched against the full URL.
    var pattern: String
    var isRegex: Bool = false
    var action: Action
    /// Delay applied before serving/failing/passing through.
    var latencyMs: Int = 0
    /// Message carried by the `.fail` error, so the app's error UI can be checked with real text.
    /// Optional so rules saved before this field existed still decode.
    var failureMessage: String?

    /// "Mock this call": a new rule that replays the captured call — same method, the path without
    /// its query (so paging and cache-busting params still match), the real status, content type and
    /// response body — ready to tweak. Includes the content type.
    static func prefilled(from transaction: HttpExchange) -> MockRule {
        let contentType = transaction.responseHeaders
            .first { $0.key.caseInsensitiveCompare("Content-Type") == .orderedSame }?.value
        let path = transaction.path.components(separatedBy: "?").first ?? transaction.path
        return MockRule(name: "Mock \(path.prefix(40))",
                                method: transaction.method,
                                pattern: path,
                                action: .mock(statusCode: transaction.statusCode ?? 200,
                                              contentType: contentType ?? "application/json",
                                              body: transaction.responseBody.capturedText ?? ""))
    }

    var outcomeSummary: String {
        if case .fail = action, let failureMessage, !failureMessage.isEmpty {
            return "Fail: \(failureMessage)"
        }
        return action.summary
    }

    func matches(method requestMethod: String, url: String) -> Bool {
        guard enabled else { return false }
        if let method, !method.isEmpty, method.caseInsensitiveCompare(requestMethod) != .orderedSame {
            return false
        }
        let trimmed = pattern.trimmingCharacters(in: .whitespaces)
        guard !trimmed.isEmpty else { return false }
        if isRegex {
            guard let regex = try? NSRegularExpression(pattern: trimmed, options: [.caseInsensitive]) else { return false }
            let range = NSRange(url.startIndex..., in: url)
            return regex.firstMatch(in: url, options: [], range: range) != nil
        }
        return url.range(of: trimmed, options: .caseInsensitive) != nil
    }
}
