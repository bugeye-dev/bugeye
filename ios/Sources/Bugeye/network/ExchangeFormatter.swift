import Foundation

extension HttpExchange {
    /// A cURL command with secrets hidden: sensitive headers, query values and JSON body keys
    /// show `Redactor.mask`. This is what every copy and share action uses by default.
    var curlCommand: String { curlCommand(masked: true) }

    /// The call verbatim, headers included. It may contain live credentials.
    var unmaskedCurlCommand: String { curlCommand(masked: false) }

    /// The URL with sensitive query values hidden.
    var maskedURL: String { Redactor.maskQuery(inURL: url) }

    private func curlCommand(masked: Bool) -> String {
        let shownURL = masked ? maskedURL : url
        let shownHeaders = masked ? Redactor.maskHeaders(requestHeaders) : requestHeaders
        var lines = ["curl -X \(method) '\(Self.singleQuoteEscaped(shownURL))'"]
        for (key, value) in shownHeaders.sorted(by: { $0.key < $1.key }) {
            lines.append("  -H '\(Self.singleQuoteEscaped(key)): \(Self.singleQuoteEscaped(value))'")
        }
        if let body = requestBody.capturedText, !body.isEmpty {
            let shownBody = masked ? Redactor.maskJSON(body) : body
            lines.append("  --data '\(Self.singleQuoteEscaped(shownBody))'")
        }
        return lines.joined(separator: " \\\n")
    }

    private static func singleQuoteEscaped(_ value: String) -> String {
        value.replacingOccurrences(of: "'", with: "'\\''")
    }
}
