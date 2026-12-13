import Foundation

extension BridgeService {
    static let source = "bridge"
    static let maxBridgeRules = 50

    /// Writes wait for the tester. The first one raises the prompt and is refused until it is answered.
    private func refusal(for client: String) -> BridgeResponse? {
        if !context.writesAllowed() {
            return .error(
                403, "writes_disabled",
                "This device is reached over the local network, which is not private, so it is read-only. Use the Simulator to change flags and mock rules."
            )
        }
        if context.approvals.isApproved {
            if context.audit.isFull {
                return .error(
                    429, "audit_full", "The list of AI changes is full. Revert all in Settings, then try again.")
            }
            return nil
        }
        if context.approvals.wasDeniedRecently {
            return .error(403, "approval_required", "The user declined. Try again in a few seconds.")
        }
        context.requestApproval(client)
        return .error(403, "approval_required", "Waiting for the user to approve on the device. Try again after.")
    }

    private func object(_ request: BridgeRequest) -> [String: Any]? {
        (try? JSONSerialization.jsonObject(with: request.body)) as? [String: Any]
    }

    private func enabled(in request: BridgeRequest) -> Bool? {
        // JSON 1 and 0 also read as Bool through Foundation, so only a real true or false counts.
        guard let number = object(request)?["enabled"] as? NSNumber, CFGetTypeID(number) == CFBooleanGetTypeID()
        else { return nil }
        return number.boolValue
    }

    func auditList() -> BridgeResponse {
        .json(["items": context.audit.changes.map(\.json), "untrusted": true])
    }

    // MARK: Flags

    func setFlag(key: String, request: BridgeRequest, client: String) -> BridgeResponse {
        if let refused = refusal(for: client) { return refused }
        let board = context.stores.flags
        guard let flag = board.flags.first(where: { $0.key == key }) else { return .notFound }
        guard let value = enabled(in: request) else {
            return .error(400, "bad_request", "Send {\"enabled\": true|false}.")
        }
        let before = board.isEnabled(key)
        let previous = board.currentOverrides[key]
        board.set(key, enabled: value)
        context.audit.record(
            client: client, action: "setFlag", target: key,
            detail: "\(flag.title): \(before ? "on" : "off") to \(value ? "on" : "off")",
            undo: .flag(key: key, previous: previous))
        return .json(BridgeEncoding.flag(flag, enabled: value))
    }

    // MARK: Mock rules

    func addMock(_ request: BridgeRequest, client: String) -> BridgeResponse {
        if let refused = refusal(for: client) { return refused }
        let book = context.stores.mocks
        var rule: MockRule
        let existing = book.snapshot()
        if existing.filter({ $0.source == Self.source }).count >= Self.maxBridgeRules {
            return .error(
                400, "bad_request", "The bridge may hold at most \(Self.maxBridgeRules) rules; delete some first.")
        }
        switch Self.parseRule(request.body, taken: Set(existing.map(\.id))) {
        case .failure(let problem): return .error(400, "bad_request", problem.message)
        case .success(let parsed): rule = parsed
        }
        rule.source = Self.source
        book.append([rule])
        context.audit.record(
            client: client, action: "addMock", target: SpecJSON.string(rule.id), detail: "Added \"\(rule.name)\"",
            undo: .removeRule(rule.id))
        return .json(BridgeEncoding.mock(rule), status: 201)
    }

    func setMockEnabled(id: String, request: BridgeRequest, client: String) -> BridgeResponse {
        if let refused = refusal(for: client) { return refused }
        guard let uuid = UUID(uuidString: id),
            let rule = context.stores.mocks.snapshot().first(where: { $0.id == uuid })
        else { return .notFound }
        guard let value = enabled(in: request) else {
            return .error(400, "bad_request", "Send {\"enabled\": true|false}.")
        }
        context.stores.mocks.setEnabled(value, for: uuid)
        var changed = rule
        changed.enabled = value
        context.audit.record(
            client: client, action: value ? "enableMock" : "disableMock", target: SpecJSON.string(uuid),
            detail: "\(value ? "Enabled" : "Disabled") \"\(rule.name)\"", undo: .setEnabled(uuid, rule.enabled))
        return .json(BridgeEncoding.mock(changed))
    }

    func deleteMock(id: String, client: String) -> BridgeResponse {
        if let refused = refusal(for: client) { return refused }
        let all = context.stores.mocks.snapshot()
        guard let uuid = UUID(uuidString: id), let index = all.firstIndex(where: { $0.id == uuid }) else {
            return .notFound
        }
        let rule = all[index]
        context.stores.mocks.delete(id: uuid)
        context.audit.record(
            client: client, action: "deleteMock", target: SpecJSON.string(uuid), detail: "Deleted \"\(rule.name)\"",
            undo: .restoreRule(rule, index: index))
        return .json(BridgeEncoding.mock(rule))
    }

    struct RuleProblem: Error { let message: String }

    /// A rule from the agent: the spec shape, checked before it can match a real call. A free `id` is kept.
    static func parseRule(_ body: Data, taken: Set<UUID>) -> Result<MockRule, RuleProblem> {
        guard var fields = (try? JSONSerialization.jsonObject(with: body)) as? [String: Any] else {
            return .failure(RuleProblem(message: "The body must be one mock rule as a JSON object."))
        }
        if let given = fields["id"] {
            guard let text = given as? String, let uuid = UUID(uuidString: text) else {
                return .failure(RuleProblem(message: "id must be a UUID."))
            }
            if taken.contains(uuid) { return .failure(RuleProblem(message: "A rule with this id already exists.")) }
        } else {
            fields["id"] = SpecJSON.string(UUID())
        }
        guard let data = try? JSONSerialization.data(withJSONObject: fields),
            let rule = try? SpecJSON.makeDecoder().decode(MockRule.self, from: data)
        else {
            return .failure(RuleProblem(message: "Not a valid mock rule (see spec/schemas/mock-rules.schema.json)."))
        }

        if rule.name.trimmingCharacters(in: .whitespaces).isEmpty {
            return .failure(RuleProblem(message: "name is empty."))
        }
        if rule.match.url.value.isEmpty { return .failure(RuleProblem(message: "match.url.value is empty.")) }
        if rule.match.url.type == .regex {
            let options: NSRegularExpression.Options = rule.match.url.caseSensitive ? [] : [.caseInsensitive]
            guard rule.match.url.value.count <= MockRegexCache.maxPatternLength,
                (try? NSRegularExpression(pattern: rule.match.url.value, options: options)) != nil
            else { return .failure(RuleProblem(message: "match.url.value is not a usable regex.")) }
        }
        let named = rule.match.query.map(\.name) + rule.match.headers.map(\.name)
        if named.contains(where: Redactor.isSensitiveName) {
            return .failure(RuleProblem(message: "A rule may not match on a sensitive header or query name."))
        }
        switch rule.action {
        case .respond(let status, _, let text, let encoding):
            guard (100...599).contains(status) else {
                return .failure(RuleProblem(message: "status must be 100 to 599."))
            }
            guard encoding.accepts(text) else { return .failure(RuleProblem(message: "body is not valid base64.")) }
        case .fail(let error, let message):
            if error == .custom, (message ?? "").isEmpty {
                return .failure(RuleProblem(message: "A custom failure needs a message."))
            }
        case .passthrough:
            // A delay would show which rule matched through the call's duration.
            if rule.delayMs != 0 { return .failure(RuleProblem(message: "A passthrough rule cannot add a delay.")) }
        }
        return .success(rule)
    }
}
