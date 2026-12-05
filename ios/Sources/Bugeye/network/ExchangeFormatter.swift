import Foundation

extension HttpExchange {
    /// A cURL command with secrets hidden: sensitive headers, query values and JSON body keys
    /// show `Redactor.mask`. Form bodies are masked too. This is what every copy and share action uses by default.
    var curlCommand: String { curlCommand(masked: true) }

    /// The call verbatim, headers included. It may contain live credentials.
    var unmaskedCurlCommand: String { curlCommand(masked: false) }

    var requestContentType: String? { requestHeader("Content-Type") }
    var responseContentType: String? { responseHeader("Content-Type") }

    /// The URL with the userinfo password and sensitive query and fragment values hidden.
    var maskedURL: String { Redactor.maskURL(url) }

    private func curlCommand(masked: Bool) -> String {
        let shownURL = masked ? maskedURL : url
        let shownHeaders = masked ? Redactor.maskHeaders(requestHeaders) : requestHeaders
        var lines = ["curl -X \(method) '\(Self.singleQuoteEscaped(shownURL))'"]
        // One -H per pair, so a repeated header is sent as repeated.
        for header in shownHeaders {
            lines.append("  -H '\(Self.singleQuoteEscaped(header.name)): \(Self.singleQuoteEscaped(header.value))'")
        }
        if let body = requestBody.capturedText, !body.isEmpty {
            let shownBody = masked ? Redactor.maskBody(body, contentType: requestContentType) : body
            lines.append("  --data '\(Self.singleQuoteEscaped(shownBody))'")
        }
        return lines.joined(separator: " \\\n")
    }

    private static func singleQuoteEscaped(_ value: String) -> String {
        value.replacingOccurrences(of: "'", with: "'\\''")
    }
}
