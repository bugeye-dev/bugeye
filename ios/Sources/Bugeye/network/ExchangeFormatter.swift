import Foundation

extension HttpExchange {
    /// Reproduces the call verbatim, headers included. It may contain live credentials.
    var curlCommand: String {
        var lines = ["curl -X \(method) '\(Self.singleQuoteEscaped(url))'"]
        for (key, value) in requestHeaders.sorted(by: { $0.key < $1.key }) {
            lines.append("  -H '\(Self.singleQuoteEscaped(key)): \(Self.singleQuoteEscaped(value))'")
        }
        if let body = requestBody.capturedText, !body.isEmpty {
            lines.append("  --data '\(Self.singleQuoteEscaped(body))'")
        }
        return lines.joined(separator: " \\\n")
    }

    private static func singleQuoteEscaped(_ value: String) -> String {
        value.replacingOccurrences(of: "'", with: "'\\''")
    }
}
