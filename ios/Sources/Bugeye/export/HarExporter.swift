import Foundation

/// Turns captured exchanges into a HAR 1.2 document, as `spec/har.md` describes.
///
/// Masked by default: header values, URL parameters and body keys go through ``Redactor`` before
/// anything is written. Unmasked output is for a tester who asked for it.
struct HarExporter {
    var masked = true
    var creatorVersion = Bugeye.version

    /// The HAR document as JSON, entries ordered by start time (oldest first).
    func data(for exchanges: [HttpExchange]) throws -> Data {
        try JSONSerialization.data(withJSONObject: document(for: exchanges),
                                   options: [.prettyPrinted, .sortedKeys, .withoutEscapingSlashes])
    }

    func document(for exchanges: [HttpExchange]) -> [String: Any] {
        // Input is usually newest first, so a later index is older on a tie.
        let ordered = exchanges.enumerated()
            .sorted { ($0.element.startedAt, -$0.offset) < ($1.element.startedAt, -$1.offset) }
            .map(\.element)
        return ["log": [
            "version": "1.2",
            "creator": ["name": "Bugeye", "version": creatorVersion],
            "entries": ordered.map(entry(for:))
        ] as [String: Any]]
    }

    // MARK: - Entry

    private func entry(for exchange: HttpExchange) -> [String: Any] {
        let duration = exchange.state == .inFlight ? 0 : max(0, exchange.durationMs ?? 0)
        return [
            "startedDateTime": Self.timestamp(exchange.startedAt),
            "time": duration,
            "request": request(of: exchange),
            "response": response(of: exchange),
            "cache": [String: Any](),
            "timings": ["blocked": -1, "dns": -1, "connect": -1, "ssl": -1,
                        "send": 0, "wait": duration, "receive": 0],
            "_bugeye": custom(for: exchange)
        ]
    }

    // MARK: - Request

    private func request(of exchange: HttpExchange) -> [String: Any] {
        let url = masked ? Redactor.maskURL(exchange.url) : exchange.url
        let headers = pairs(exchange.orderedRequestHeaders, or: exchange.requestHeaders)
        let contentType = Self.value("Content-Type", in: headers)
        var request: [String: Any] = [
            "method": exchange.method,
            "url": url,
            "httpVersion": "unknown",
            "headers": headers.map(Self.json(_:)),
            "cookies": requestCookies(headers: exchange.orderedRequestHeaders ?? sorted(exchange.requestHeaders)),
            "queryString": Self.queryString(of: url),
            "headersSize": -1,
            "bodySize": Self.bodySize(exchange.requestBody)
        ]
        if let post = postData(exchange.requestBody, contentType: contentType) { request["postData"] = post }
        return request
    }

    private func postData(_ body: PayloadState, contentType: String?) -> [String: Any]? {
        switch body {
        case .absent, .tooLarge, .notReadable:
            return nil
        case .captured(let text, _):
            return ["mimeType": contentType ?? "", "text": shown(text, contentType: contentType)]
        case .binary(_, let base64):
            guard let base64 else { return nil }
            return ["mimeType": contentType ?? "", "text": base64, "_encoding": "base64"]
        }
    }

    private func requestCookies(headers: [HeaderPair]) -> [[String: Any]] {
        headers.filter { $0.name.caseInsensitiveCompare("Cookie") == .orderedSame }.flatMap { header in
            header.value.split(separator: ";").compactMap { part -> [String: Any]? in
                let trimmed = part.trimmingCharacters(in: .whitespaces)
                guard !trimmed.isEmpty else { return nil }
                let (name, value) = Self.split(trimmed)
                return ["name": name, "value": masked ? Redactor.mask : value]
            }
        }
    }

    // MARK: - Response

    private func response(of exchange: HttpExchange) -> [String: Any] {
        guard exchange.state == .completed, let status = exchange.statusCode else {
            return failedResponse(of: exchange)
        }
        let headers = pairs(exchange.orderedResponseHeaders, or: exchange.responseHeaders)
        let contentType = Self.value("Content-Type", in: headers)
        var content: [String: Any] = ["size": Self.contentSize(exchange.responseBody),
                                      "mimeType": contentType ?? "x-unknown"]
        switch exchange.responseBody {
        case .captured(let text, _):
            content["text"] = shown(text, contentType: contentType)
        case .binary(_, let base64?):
            content["text"] = base64
            content["encoding"] = "base64"
        default:
            break
        }
        let location = Self.value("Location", in: headers) ?? ""
        return [
            "status": status,
            "statusText": exchange.reasonPhrase ?? "",
            "httpVersion": "unknown",
            "headers": headers.map(Self.json(_:)),
            "cookies": responseCookies(headers: exchange.orderedResponseHeaders ?? sorted(exchange.responseHeaders)),
            "content": content,
            "redirectURL": masked ? Redactor.maskURL(location) : location,
            "headersSize": -1,
            "bodySize": Self.bodySize(exchange.responseBody)
        ]
    }

    /// Still in flight, or failed before a response: status 0 and an empty body.
    private func failedResponse(of exchange: HttpExchange) -> [String: Any] {
        var response: [String: Any] = [
            "status": 0, "statusText": "", "httpVersion": "unknown",
            "headers": [[String: Any]](), "cookies": [[String: Any]](),
            "content": ["size": 0, "mimeType": "x-unknown"] as [String: Any],
            "redirectURL": "", "headersSize": -1, "bodySize": -1
        ]
        if exchange.state == .failed {
            response["_error"] = exchange.errorDescription ?? "Failed"
        }
        return response
    }

    private func responseCookies(headers: [HeaderPair]) -> [[String: Any]] {
        headers.filter { $0.name.caseInsensitiveCompare("Set-Cookie") == .orderedSame }.flatMap { header in
            Self.splitSetCookies(header.value).compactMap(cookie(fromSetCookie:))
        }
    }

    private func cookie(fromSetCookie text: String) -> [String: Any]? {
        var parts = text.split(separator: ";", omittingEmptySubsequences: true)
            .map { $0.trimmingCharacters(in: .whitespaces) }
        guard !parts.isEmpty else { return nil }
        let (name, value) = Self.split(parts.removeFirst())
        var cookie: [String: Any] = ["name": name, "value": masked ? Redactor.mask : value]
        for attribute in parts {
            let (key, attributeValue) = Self.split(attribute)
            switch key.lowercased() {
            case "path": cookie["path"] = attributeValue
            case "domain": cookie["domain"] = attributeValue
            case "expires":
                if let date = Self.cookieDate.date(from: attributeValue) { cookie["expires"] = Self.timestamp(date) }
            case "httponly": cookie["httpOnly"] = true
            case "secure": cookie["secure"] = true
            default: break
            }
        }
        return cookie
    }

    // MARK: - _bugeye

    private func custom(for exchange: HttpExchange) -> [String: Any] {
        let responseState: [String: Any] = exchange.state == .completed
            ? Self.bodyState(exchange.responseBody) : ["state": "absent"]
        var custom: [String: Any] = [:]
        custom["id"] = SpecJSON.string(exchange.id)
        custom["state"] = Self.stateName(exchange.state)
        custom["requestBodyState"] = Self.bodyState(exchange.requestBody)
        custom["responseBodyState"] = responseState
        if let name = exchange.mockRuleName {
            var mock: [String: Any] = ["ruleName": name, "action": Self.mockAction(of: exchange),
                                       "delayMs": exchange.injectedLatencyMs]
            if let id = exchange.mockRuleId { mock["ruleId"] = SpecJSON.string(id) }
            custom["mock"] = mock
        }
        if exchange.isRedirectHop { custom["redirectHop"] = true }
        return custom
    }

    private static func stateName(_ state: HttpExchange.State) -> String {
        switch state {
        case .inFlight: return "inFlight"
        case .completed: return "completed"
        case .failed: return "failed"
        }
    }

    /// The exchange does not record the rule's action, so it is read from the outcome.
    private static func mockAction(of exchange: HttpExchange) -> String {
        if exchange.mockReachedNetwork { return "passthrough" }
        return exchange.state == .failed ? "fail" : "respond"
    }

    /// The body-capture object without `text` and `encoding`.
    private static func bodyState(_ body: PayloadState) -> [String: Any] {
        switch body {
        case .absent: return ["state": "absent"]
        case .captured(_, let bytes): return ["state": "captured", "byteCount": bytes]
        case .tooLarge(let bytes): return ["state": "tooLarge", "byteCount": bytes]
        case .notReadable(let reason): return ["state": "notReadable", "reason": reason]
        case .binary(let bytes, _): return ["state": "binary", "byteCount": bytes]
        }
    }

    // MARK: - Helpers

    private func shown(_ text: String, contentType: String?) -> String {
        masked ? Redactor.maskBody(text, contentType: contentType) : text
    }

    /// Headers in order, sensitive values masked when exporting masked.
    private func pairs(_ ordered: [HeaderPair]?, or dictionary: [String: String]) -> [HeaderPair] {
        let list = ordered ?? sorted(dictionary)
        guard masked else { return list }
        return list.map { Redactor.isSensitiveName($0.name) ? HeaderPair(name: $0.name, value: Redactor.mask) : $0 }
    }

    /// A dictionary has no order; sort by name so the output is stable.
    private func sorted(_ headers: [String: String]) -> [HeaderPair] {
        headers.sorted { $0.key.lowercased() < $1.key.lowercased() || ($0.key.lowercased() == $1.key.lowercased() && $0.key < $1.key) }
            .map { HeaderPair(name: $0.key, value: $0.value) }
    }

    private static func json(_ pair: HeaderPair) -> [String: Any] {
        ["name": pair.name, "value": pair.value]
    }

    private static func value(_ name: String, in headers: [HeaderPair]) -> String? {
        headers.first { $0.name.caseInsensitiveCompare(name) == .orderedSame }?.value
    }

    /// `bodySize`: the known byte count, else the text length, else -1 (0 for no body).
    private static func bodySize(_ body: PayloadState) -> Int {
        switch body {
        case .absent: return 0
        case .captured(_, let bytes): return bytes
        case .tooLarge(let bytes): return bytes
        case .binary(let bytes, _): return bytes
        case .notReadable: return -1
        }
    }

    /// `content.size`: like `bodySize`, but 0 when unknown (the field may not be negative).
    private static func contentSize(_ body: PayloadState) -> Int {
        max(0, bodySize(body))
    }

    /// `[{name, value}]` from the query of `url`, in order, percent-decoded. A `#fragment` is not part of it.
    static func queryString(of url: String) -> [[String: Any]] {
        let beforeFragment = url.split(separator: "#", maxSplits: 1, omittingEmptySubsequences: false).first ?? ""
        guard let question = beforeFragment.firstIndex(of: "?") else { return [] }
        return beforeFragment[beforeFragment.index(after: question)...]
            .split(separator: "&", omittingEmptySubsequences: true).map { pair in
                let (name, value) = split(String(pair))
                return ["name": name.removingPercentEncoding ?? name, "value": value.removingPercentEncoding ?? value]
            }
    }

    /// `name=value` into its two halves; a text without `=` is all name.
    private static func split(_ text: String) -> (String, String) {
        guard let equals = text.firstIndex(of: "=") else { return (text, "") }
        return (String(text[..<equals]), String(text[text.index(after: equals)...]))
    }

    /// Foundation folds repeated `Set-Cookie` headers into one comma-joined value; the comma that
    /// starts a new cookie is followed by `name=`, unlike the comma inside an `Expires` date.
    private static func splitSetCookies(_ value: String) -> [String] {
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

    /// ISO 8601 UTC with milliseconds, e.g. `2026-12-05T10:40:00.000Z`.
    static func timestamp(_ date: Date) -> String {
        let formatter = ISO8601DateFormatter()
        formatter.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        formatter.timeZone = TimeZone(secondsFromGMT: 0)
        return formatter.string(from: date)
    }

    private static let cookieDate: DateFormatter = {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = TimeZone(secondsFromGMT: 0)
        formatter.dateFormat = "EEE, dd MMM yyyy HH:mm:ss zzz"
        return formatter
    }()
}
