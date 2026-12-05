import Foundation

extension HttpExchange {
    var curlCommand: String { curlCommand(masked: true) }

    /// May contain live credentials.
    var unmaskedCurlCommand: String { curlCommand(masked: false) }

    var requestContentType: String? { requestHeader("Content-Type") }
    var responseContentType: String? { responseHeader("Content-Type") }

    var maskedURL: String { Redactor.maskURL(url) }

    private func curlCommand(masked: Bool) -> String {
        let shownURL = masked ? maskedURL : url
        let shownHeaders = masked ? Redactor.maskHeaders(requestHeaders) : requestHeaders
        var lines = ["curl -X \(method) '\(Self.singleQuoteEscaped(shownURL))'"]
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
