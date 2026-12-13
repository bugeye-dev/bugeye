import Foundation

/// The stores the bridge reads and changes. Tests pass their own.
struct BridgeStores {
    var traffic: TrafficLog
    var events: EventLog
    var sdkEvents: SdkEventLog
    var crashes: CrashLog
    var flags: FlagBoard
    var mocks: MockBook

    static var live: BridgeStores {
        BridgeStores(
            traffic: .shared, events: .shared, sdkEvents: .shared, crashes: .shared, flags: .shared,
            mocks: .shared)
    }
}

/// Everything here is masked with the same rules as an export; there is no switch to turn that off.
enum BridgeEncoding {
    static let bodyCap = 256 * 1024
    static let slowMs = 1000

    private static let har = HarExporter(masked: true)

    static func summary(_ call: HttpExchange) -> [String: Any] {
        let item: [String: Any] = [
            "id": SpecJSON.string(call.id), "method": call.method, "url": Redactor.maskURL(call.url),
            "mocked": call.isMocked, "timestamp": SpecJSON.milliseconds(call.startedAt),
            "status": call.statusCode as Any? ?? NSNull(), "durationMs": call.durationMs as Any? ?? NSNull()
        ]
        return item
    }

    static func exchange(_ call: HttpExchange) -> [String: Any] {
        let requestType = call.requestHeader("Content-Type")
        let request: [String: Any] = [
            "method": call.method, "url": Redactor.maskURL(call.url),
            "headers": headers(call.requestHeaders), "body": body(call.requestBody, contentType: requestType)
        ]
        var result: [String: Any] = [
            "id": SpecJSON.string(call.id), "startedAt": SpecJSON.milliseconds(call.startedAt),
            "state": HarExporter.stateName(call.state), "request": request
        ]
        if call.state != .inFlight { result["durationMs"] = max(0, call.durationMs ?? 0) }
        if let ttfb = call.timeToHeadersMs { result["timeToHeadersMs"] = ttfb }
        if call.state == .completed, let status = call.statusCode {
            let responseType = call.responseHeader("Content-Type")
            result["response"] = [
                "status": status,
                "statusText": call.reasonPhrase.flatMap { $0.isEmpty ? nil : $0 } ?? ReasonPhrase.of(status),
                "headers": headers(call.responseHeaders), "body": body(call.responseBody, contentType: responseType)
            ]
        }
        if call.state == .failed {
            result["error"] = Redactor.maskBody(call.errorDescription ?? "Failed")
        }
        if call.mockRuleName != nil || call.mockRuleId != nil {
            var mock: [String: Any] = [
                "ruleName": call.mockRuleName ?? "", "action": HarExporter.mockAction(of: call),
                "delayMs": call.injectedLatencyMs
            ]
            if let id = call.mockRuleId { mock["ruleId"] = SpecJSON.string(id) }
            result["mock"] = mock
        }
        if call.isRedirectHop { result["redirectHop"] = true }
        return result
    }

    private static func headers(_ list: [HeaderPair]) -> [[String: String]] {
        Redactor.maskHeaders(list).map { ["name": $0.name, "value": $0.value] }
    }

    static func body(_ payload: PayloadState, contentType: String?) -> [String: Any] {
        var result = HarExporter.bodyState(payload)
        switch payload {
        case .captured(let text, _):
            let masked = har.shown(text, contentType: contentType)
            result["encoding"] = "utf8"
            if masked.utf8.count > bodyCap {
                result["state"] = "truncated"
                result["truncated"] = true
                result["text"] = cut(masked)
            } else {
                result["text"] = masked
            }
        case .binary(_, let base64, let reason):
            if let shown = har.shownBinary(base64, reason: reason, contentType: contentType) {
                result["encoding"] = "base64"
                if shown.utf8.count > bodyCap {
                    // Whole groups of four, so the cut text still decodes.
                    result["state"] = "truncated"
                    result["truncated"] = true
                    result["text"] = String(shown.prefix(bodyCap / 4 * 4))
                } else {
                    result["text"] = shown
                }
            }
        default:
            break
        }
        return result
    }

    /// Keeps whole characters.
    static func cut(_ text: String, to limit: Int = bodyCap) -> String {
        var end = text.utf8.index(text.utf8.startIndex, offsetBy: min(limit, text.utf8.count))
        while end > text.utf8.startIndex, String(text.utf8[..<end]) == nil { end = text.utf8.index(before: end) }
        return String(text.utf8[..<end]) ?? ""
    }

    static func crash(_ entry: CrashEntry) -> [String: Any] {
        let capped = entry.capped()
        let safe = CrashEntry(
            id: capped.id, kind: capped.kind, type: capped.type,
            message: capped.message.map(BridgeFreeText.mask),
            stackTrace: capped.stackTrace.map(BridgeFreeText.mask), threadName: capped.threadName,
            timestamp: capped.timestamp,
            details: capped.details.reduce(into: [:]) { result, pair in
                result[pair.key] = Redactor.isSensitiveName(pair.key) ? Redactor.mask : BridgeFreeText.mask(pair.value)
            })
        return object(safe)
    }

    /// A mock rule as the spec writes it, masked.
    static func mock(_ rule: MockRule) -> [String: Any] { object(rule.masked()) }

    private static func object<T: Encodable>(_ value: T) -> [String: Any] {
        guard let data = try? SpecJSON.makeEncoder().encode(value),
            let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
        else { return [:] }
        return json
    }

    static func flag(_ flag: Flag, enabled: Bool) -> [String: Any] {
        var item: [String: Any] = [
            "key": flag.key, "title": flag.title, "defaultValue": flag.defaultEnabled, "enabled": enabled
        ]
        if !flag.summary.isEmpty { item["description"] = flag.summary }
        return item
    }
}

extension BridgeService {
    private static let listCap = 200
    private static let listDefault = 50

    /// Lists wrap their rows so the agent can see the data came from the app, not from us.
    private func list(_ items: [[String: Any]]) -> BridgeResponse {
        .json(["items": items, "untrusted": true])
    }

    private func limit(_ request: BridgeRequest) -> Int? {
        guard let raw = request.query["limit"] else { return Self.listDefault }
        guard let value = Int(raw), value > 0 else { return nil }
        return min(value, Self.listCap)
    }

    private func since(_ request: BridgeRequest) -> Int64?? {
        guard let raw = request.query["since"] else { return .some(nil) }
        guard let value = Int64(raw) else { return nil }
        return .some(value)
    }

    private func badQuery(_ name: String) -> BridgeResponse {
        .error(400, "bad_request", "Bad \(name).")
    }

    func networkList(_ request: BridgeRequest) -> BridgeResponse {
        guard let limit = limit(request) else { return badQuery("limit") }
        guard let sinceValue = since(request) else { return badQuery("since") }
        let filter = request.query["status"]
        guard [nil, "failed", "slow", "mocked"].contains(filter) else { return badQuery("status") }
        let query = request.query["q"] ?? ""
        var rows: [[String: Any]] = []
        for call in context.stores.traffic.transactions {
            if let sinceValue, SpecJSON.milliseconds(call.startedAt) <= sinceValue { continue }
            if !query.isEmpty, !Self.matches(masked: call, query: query) { continue }
            switch filter {
            case "failed": if !(call.state == .failed || (call.statusCode ?? 0) >= 400) { continue }
            case "slow": if (call.durationMs ?? 0) < BridgeEncoding.slowMs { continue }
            case "mocked": if !call.isMocked { continue }
            default: break
            }
            rows.append(BridgeEncoding.summary(call))
            if rows.count == limit { break }
        }
        return list(rows)
    }

    /// Case-insensitive substring of the masked url, method or host, or the exact status.
    private static func matches(masked call: HttpExchange, query: String) -> Bool {
        let needle = query.trimmingCharacters(in: .whitespaces)
        guard !needle.isEmpty else { return true }
        let url = Redactor.maskURL(call.url)
        let host = URL(string: url)?.host ?? call.host
        return [url, call.method, host].contains { $0.range(of: needle, options: .caseInsensitive) != nil }
            || call.statusCode.map(String.init) == needle
    }

    private static func text(of object: [String: Any]) -> String {
        (try? JSONSerialization.data(withJSONObject: object)).flatMap { String(data: $0, encoding: .utf8) } ?? ""
    }

    func networkCall(id: String) -> BridgeResponse {
        guard let uuid = UUID(uuidString: id),
            let call = context.stores.traffic.transactions.first(where: { $0.id == uuid })
        else { return .notFound }
        var result = BridgeEncoding.exchange(call)
        result["untrusted"] = true
        return .json(result)
    }

    func eventList(_ request: BridgeRequest) -> BridgeResponse {
        guard let limit = limit(request) else { return badQuery("limit") }
        guard let sinceValue = since(request) else { return badQuery("since") }
        let query = request.query["q"] ?? ""
        let stores = context.stores
        let all = stores.events.records + stores.sdkEvents.eventsBySdk.values.flatMap { $0 }
        let exporter = EventsExporter(masked: true)
        let rows =
            all.sorted { $0.timestamp > $1.timestamp }
            .filter { sinceValue == nil || SpecJSON.milliseconds($0.timestamp) > sinceValue! }
            .map { exporter.record(for: $0) }
            // Matched on the masked record, so a search cannot probe a hidden value.
            .filter { query.isEmpty || Self.text(of: $0).range(of: query, options: .caseInsensitive) != nil }
            .prefix(limit)
        return list(Array(rows))
    }

    func crashList(_ request: BridgeRequest) -> BridgeResponse {
        guard let limit = limit(request) else { return badQuery("limit") }
        let rows = context.stores.crashes.records.sorted { $0.timestamp > $1.timestamp }.prefix(limit)
        return list(rows.map(BridgeEncoding.crash))
    }

    func flagList() -> BridgeResponse {
        let board = context.stores.flags
        return list(board.flags.map { BridgeEncoding.flag($0, enabled: board.isEnabled($0.key)) })
    }

    func mockList() -> BridgeResponse {
        list(context.stores.mocks.snapshot().map(BridgeEncoding.mock))
    }

    func session(_ reply: @escaping (BridgeResponse) -> Void) {
        let snapshot = context.snapshot()
        DispatchQueue.global(qos: .utility).async {
            do {
                let url = try SessionExporter().export(snapshot, options: SessionExportOptions(forAgent: true))
                defer { ExportFiles.discard(url) }
                let data = try Data(contentsOf: url)
                var response = BridgeResponse(status: 200, body: data)
                response.contentType = "application/zip"
                response.headers["Content-Disposition"] = "attachment; filename=\"\(url.lastPathComponent)\""
                reply(response)
            } catch {
                reply(.error(500, "internal_error", "The session could not be built."))
            }
        }
    }
}
