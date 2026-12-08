import Foundation

extension CallInfo {
    /// Nil when the captured URL doesn't parse.
    init?(_ call: HttpExchange) {
        guard let url = URL(string: call.url) else { return nil }
        self.init(
            method: call.method, url: url, status: call.statusCode,
            requestHeaders: Self.joined(call.requestHeaders), responseHeaders: Self.joined(call.responseHeaders),
            requestBody: call.requestBody.capturedText, responseBody: call.responseBody.capturedText,
            bodyTruncated: Self.isCut(call.requestBody) || Self.isCut(call.responseBody))
    }

    /// Repeated names, in any case, become one entry under the first spelling, values joined with `, `.
    static func joined(_ headers: [HeaderPair]) -> Headers {
        var names: [String: String] = [:]
        var result: [String: String] = [:]
        for header in headers {
            let lower = header.name.lowercased()
            if let name = names[lower] {
                result[name, default: ""] += ", " + header.value
            } else {
                names[lower] = header.name
                result[header.name] = header.value
            }
        }
        return Headers(all: result)
    }

    /// Cut at the capture limit, or media kept as its size only.
    private static func isCut(_ body: PayloadState) -> Bool {
        if case .tooLarge = body { return true }
        return body.notKeptNote != nil
    }
}

enum CallActions {
    /// Call actions whose form is registered and whose `matches` said yes within 500 ms, in registration order.
    static func matching(_ call: CallInfo, among tools: [ToolItem]) async -> [ToolItem] {
        let forms = Set(
            tools.compactMap { item -> String? in
                if case .form = item.kind { return item.id }
                return nil
            })
        let checks = tools.compactMap { item -> (ToolItem, Pending<Bool>)? in
            guard case .callAction(let form, let matches, _) = item.kind, forms.contains(form) else { return nil }
            return (item, ToolCalls.start(limit: ToolCalls.matchLimit) { try await matches(call) })
        }
        var matched: [ToolItem] = []
        for (item, check) in checks {
            if await check.value() == .value(true) { matched.append(item) }
        }
        return matched
    }

    /// The form to open: filled in by `prefill` within 2 s, or with its defaults and the error.
    static func launch(_ action: ToolItem, for call: CallInfo) async -> FormLaunch? {
        guard case .callAction(let form, _, let prefill) = action.kind else { return nil }
        switch await ToolCalls.start(limit: ToolCalls.readLimit, { try await prefill(call) }).value() {
        case .value(let values):
            return FormLaunch(formId: form, prefill: values, note: .filled(from: "\(call.method) \(call.url.path)"))
        case .failed(let message): return FormLaunch(formId: form, note: .failed(message))
        case .timedOut: return FormLaunch(formId: form, note: .failed("Timed out"))
        }
    }
}
