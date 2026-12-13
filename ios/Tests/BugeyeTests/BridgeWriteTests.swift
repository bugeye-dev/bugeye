import XCTest
@testable import Bugeye

final class BridgeWriteTests: XCTestCase {
    private var api: BridgeHarness!
    private var prompts: [String] = []

    override func setUp() {
        super.setUp()
        api = BridgeHarness(test: self)
        api.fill()
        api.context.requestApproval = { [unowned self] in prompts.append($0) }
        api.stores.flags.register([
            Flag(key: "new_checkout", title: "New checkout", defaultEnabled: false),
            Flag(key: "dark", title: "Dark", defaultEnabled: true)
        ])
        settle()
    }

    private func approve() { api.context.approvals.approve() }

    private let rule: [String: Any] = [
        "name": "Stub login",
        "match": ["method": "POST", "url": ["type": "contains", "value": "/login"]],
        "action": [
            "type": "respond", "status": 503, "headers": [["name": "Content-Type", "value": "application/json"]],
            "body": #"{"error":"down"}"#
        ]
    ]

    private func rules() -> [MockRule] { api.stores.mocks.snapshot() }

    // MARK: approval

    func testFirstWriteIsRefusedAndRaisesThePrompt() {
        let response = api.call("/v1/flags/new_checkout", method: "PUT", body: ["enabled": true])
        XCTAssertEqual(response.status, 403)
        XCTAssertEqual((api.json(response)["error"] as? [String: Any])?["code"] as? String, "approval_required")
        XCTAssertEqual(prompts, ["Test client"])
        XCTAssertFalse(api.stores.flags.isEnabled("new_checkout"))
        XCTAssertTrue(api.context.audit.changes.isEmpty)
    }

    func testEveryWriteKindNeedsApproval() {
        let id = SpecJSON.string(rules()[0].id)
        for (method, path, body) in [
            ("PUT", "/v1/flags/dark", ["enabled": false] as Any), ("POST", "/v1/mocks", rule as Any),
            ("PATCH", "/v1/mocks/\(id)", ["enabled": false] as Any), ("DELETE", "/v1/mocks/\(id)", NSNull())
        ] {
            let response = api.call(path, method: method, body: body is NSNull ? nil : body)
            XCTAssertEqual(response.status, 403, "\(method) \(path)")
        }
        XCTAssertEqual(rules().count, 1)
        XCTAssertTrue(rules()[0].enabled)
    }

    func testApprovalCoversEveryClientAndShowsInInfo() {
        XCTAssertEqual(api.json(api.call("/v1/info"))["writesApproved"] as? Bool, false)
        approve()
        XCTAssertEqual(api.json(api.call("/v1/info", client: "Claude"))["writesApproved"] as? Bool, true)
        XCTAssertEqual(api.json(api.call("/v1/info", client: "Other"))["writesApproved"] as? Bool, true)
        let allowed = api.call("/v1/flags/dark", method: "PUT", body: ["enabled": false], client: "Claude")
        XCTAssertEqual(allowed.status, 200)
    }

    func testApprovalEndsAfterAnHour() {
        var now = Date(timeIntervalSince1970: 5_000)
        api.context.approvals.clock = { now }
        approve()
        XCTAssertEqual(api.call("/v1/flags/dark", method: "PUT", body: ["enabled": false]).status, 200)
        now = now.addingTimeInterval(BridgeApprovals.lifetime + 1)
        XCTAssertEqual(api.call("/v1/flags/dark", method: "PUT", body: ["enabled": true]).status, 403)
        XCTAssertEqual(prompts, ["Test client"])
    }

    func testADeniedClientIsNotPromptedAgainRightAway() {
        api.context.approvals.deny()
        let response = api.call("/v1/flags/dark", method: "PUT", body: ["enabled": false])
        XCTAssertEqual(response.status, 403)
        XCTAssertTrue(prompts.isEmpty)
        XCTAssertTrue(api.stores.flags.isEnabled("dark"))
    }

    func testReadsStillWorkBeforeApproval() {
        XCTAssertEqual(api.call("/v1/flags").status, 200)
        XCTAssertEqual(api.call("/v1/mocks").status, 200)
        XCTAssertTrue(prompts.isEmpty)
    }

    func testUnlistedWritesAreNotFoundEvenWhenApproved() {
        approve()
        for (method, path) in [
            ("POST", "/v1/flags"), ("DELETE", "/v1/flags/dark"), ("PUT", "/v1/mocks"), ("POST", "/v1/preferences"),
            ("POST", "/v1/network"), ("DELETE", "/v1/network"), ("POST", "/v1/tools/run"), ("PUT", "/v1/settings")
        ] {
            XCTAssertEqual(api.call(path, method: method, body: [:]).status, 404, "\(method) \(path)")
        }
    }

    // MARK: flags

    func testSetFlagChangesItAndReturnsTheFlag() {
        approve()
        let response = api.call("/v1/flags/new_checkout", method: "PUT", body: ["enabled": true])
        XCTAssertEqual(response.status, 200)
        let flag = api.json(response)
        XCTAssertEqual(flag["key"] as? String, "new_checkout")
        XCTAssertEqual(flag["enabled"] as? Bool, true)
        XCTAssertTrue(api.stores.flags.isEnabled("new_checkout"))
        let listed = api.items(api.call("/v1/flags")).first { ($0["key"] as? String) == "new_checkout" }
        XCTAssertEqual(listed?["enabled"] as? Bool, true)
    }

    func testSetFlagRejectsUnknownKeysAndBadBodies() {
        approve()
        XCTAssertEqual(api.call("/v1/flags/nope", method: "PUT", body: ["enabled": true]).status, 404)
        for body in [[:], ["enabled": "yes"], ["enabled": 1]] as [[String: Any]] {
            XCTAssertEqual(api.call("/v1/flags/dark", method: "PUT", body: body).status, 400, "\(body)")
        }
        XCTAssertEqual(api.call("/v1/flags/dark", method: "PUT").status, 400)
        XCTAssertTrue(api.context.audit.changes.isEmpty)
    }

    // MARK: mock rules

    func testAddMockMarksItAsBridgeAndGivesItAnId() throws {
        approve()
        let response = api.call("/v1/mocks", method: "POST", body: rule)
        XCTAssertEqual(response.status, 201)
        let added = api.json(response)
        XCTAssertNotNil(UUID(uuidString: added["id"] as? String ?? ""))
        XCTAssertEqual(added["source"] as? String, "bridge")
        XCTAssertEqual(added["name"] as? String, "Stub login")
        XCTAssertEqual(added["enabled"] as? Bool, true)
        let stored = try XCTUnwrap(rules().last)
        XCTAssertEqual(stored.source, "bridge")
        XCTAssertEqual(SpecJSON.string(stored.id), added["id"] as? String)
        XCTAssertTrue(stored.matches(method: "POST", url: "https://x.test/login", headers: []))
        XCTAssertNil(rules()[0].source, "the tester's own rule is not marked")
    }

    func testAddMockKeepsAFreeIdAndRefusesATakenOne() {
        approve()
        let free = UUID()
        var body = rule
        body["id"] = SpecJSON.string(free)
        XCTAssertEqual(
            api.json(api.call("/v1/mocks", method: "POST", body: body))["id"] as? String, SpecJSON.string(free))
        XCTAssertEqual(api.call("/v1/mocks", method: "POST", body: body).status, 400)
        XCTAssertEqual(rules().count, 2)
        body["id"] = "nope"
        XCTAssertEqual(api.call("/v1/mocks", method: "POST", body: body).status, 400)
    }

    func testAddMockRejectsBadRules() {
        approve()
        func with(_ edit: (inout [String: Any]) -> Void) -> [String: Any] {
            var copy = rule
            edit(&copy)
            return copy
        }
        let bad: [[String: Any]] = [
            [:], ["name": "x"], with { $0["name"] = " " },
            with { $0["match"] = ["url": ["type": "regex", "value": "("]] },
            with { $0["match"] = ["url": ["type": "bogus", "value": "x"]] },
            with { $0["match"] = ["url": ["type": "contains", "value": ""]] },
            with { $0["action"] = ["type": "respond", "status": 99, "headers": [], "body": ""] },
            with {
                $0["action"] = ["type": "respond", "status": 200, "headers": [], "body": "!!", "bodyEncoding": "base64"]
            },
            with { $0["action"] = ["type": "fail", "error": "custom"] },
            with { $0["action"] = ["type": "explode"] }
        ]
        for (index, body) in bad.enumerated() {
            let response = api.call("/v1/mocks", method: "POST", body: body)
            XCTAssertEqual(response.status, 400, "case \(index)")
            XCTAssertEqual((api.json(response)["error"] as? [String: Any])?["code"] as? String, "bad_request")
        }
        XCTAssertEqual(api.call("/v1/mocks", method: "POST").status, 400)
        XCTAssertEqual(rules().count, 1)
    }

    func testAtMost50BridgeRules() {
        approve()
        for _ in 0..<BridgeService.maxBridgeRules {
            XCTAssertEqual(api.call("/v1/mocks", method: "POST", body: rule).status, 201)
        }
        XCTAssertEqual(api.call("/v1/mocks", method: "POST", body: rule).status, 400)
        XCTAssertEqual(rules().count, 1 + BridgeService.maxBridgeRules)
    }

    func testPatchTogglesARuleAndDeleteRemovesIt() {
        approve()
        let id = SpecJSON.string(rules()[0].id)
        let off = api.call("/v1/mocks/\(id)", method: "PATCH", body: ["enabled": false])
        XCTAssertEqual(off.status, 200)
        XCTAssertEqual(api.json(off)["enabled"] as? Bool, false)
        XCTAssertFalse(rules()[0].enabled)
        XCTAssertEqual(api.call("/v1/mocks/\(id)", method: "PATCH", body: ["enabled": 3]).status, 400)
        let gone = api.call("/v1/mocks/\(id)", method: "DELETE")
        XCTAssertEqual(gone.status, 200)
        XCTAssertEqual(api.json(gone)["id"] as? String, id)
        XCTAssertTrue(rules().isEmpty)
        XCTAssertEqual(api.call("/v1/mocks/\(id)", method: "DELETE").status, 404)
        XCTAssertEqual(api.call("/v1/mocks/\(id)", method: "PATCH", body: ["enabled": true]).status, 404)
        XCTAssertEqual(api.call("/v1/mocks/not-an-id", method: "DELETE").status, 404)
    }

    func testWriteRepliesAreMasked() {
        approve()
        var body = rule
        body["action"] = [
            "type": "respond", "status": 200, "headers": [["name": "Set-Cookie", "value": "sid=reply-cookie"]],
            "body": #"{"accessToken":"reply-secret"}"#
        ]
        let response = api.call("/v1/mocks", method: "POST", body: body)
        let text = String(decoding: response.body, as: UTF8.self)
        XCTAssertFalse(text.contains("reply-secret"))
        XCTAssertFalse(text.contains("reply-cookie"))
        XCTAssertTrue(text.contains("••••"))
        XCTAssertTrue(String(describing: rules().last?.action).contains("reply-secret"), "stored as sent")
    }

    // MARK: audit and revert

    func testAuditListsEveryWriteNewestFirst() {
        approve()
        let id = SpecJSON.string(rules()[0].id)
        _ = api.call("/v1/flags/dark", method: "PUT", body: ["enabled": false], client: "Test client")
        _ = api.call("/v1/mocks/\(id)", method: "PATCH", body: ["enabled": false])
        _ = api.call("/v1/mocks", method: "POST", body: rule)
        _ = api.call("/v1/mocks/\(id)", method: "DELETE")
        let response = api.call("/v1/audit")
        XCTAssertEqual(api.json(response)["untrusted"] as? Bool, true)
        let rows = api.items(response)
        XCTAssertEqual(
            rows.compactMap { $0["action"] as? String }, ["deleteMock", "addMock", "disableMock", "setFlag"])
        XCTAssertEqual(rows[3]["target"] as? String, "dark")
        XCTAssertEqual(rows[3]["client"] as? String, "Test client")
        XCTAssertEqual(rows[2]["target"] as? String, id)
        XCTAssertNotNil(rows[0]["timestamp"] as? Int64)
        XCTAssertNotNil(rows[0]["detail"] as? String)
        XCTAssertEqual(rows[0]["reverted"] as? Bool, false)
    }

    func testRefusedAndBadWritesLeaveNoAuditEntry() {
        _ = api.call("/v1/flags/dark", method: "PUT", body: ["enabled": false])
        approve()
        _ = api.call("/v1/flags/dark", method: "PUT", body: ["bad": 1])
        XCTAssertTrue(api.items(api.call("/v1/audit")).isEmpty)
    }

    func testRevertAllRestoresFlagsAndRules() throws {
        approve()
        let original = rules()[0]
        let id = SpecJSON.string(original.id)
        // The flag had a saved choice before; the other had none.
        api.stores.flags.set("dark", enabled: true)
        settle()
        _ = api.call("/v1/flags/dark", method: "PUT", body: ["enabled": false])
        _ = api.call("/v1/flags/new_checkout", method: "PUT", body: ["enabled": true])
        _ = api.call("/v1/mocks/\(id)", method: "PATCH", body: ["enabled": false])
        _ = api.call("/v1/mocks", method: "POST", body: rule)
        _ = api.call("/v1/mocks/\(id)", method: "DELETE")
        XCTAssertEqual(rules().count, 1)
        XCTAssertEqual(api.context.audit.revertableCount, 5)

        XCTAssertEqual(api.context.audit.revertAll(in: api.stores), 5)
        settle()
        XCTAssertEqual(rules(), [original])
        XCTAssertTrue(api.stores.flags.isEnabled("dark"))
        XCTAssertEqual(api.stores.flags.currentOverrides["dark"], true)
        XCTAssertFalse(api.stores.flags.isEnabled("new_checkout"))
        XCTAssertNil(api.stores.flags.currentOverrides["new_checkout"], "no saved choice again")
        XCTAssertEqual(api.context.audit.revertableCount, 0)
        XCTAssertTrue(api.items(api.call("/v1/audit")).allSatisfy { $0["reverted"] as? Bool == true })
        XCTAssertEqual(api.context.audit.revertAll(in: api.stores), 0)
    }

    func testRevertPutsADeletedRuleBackInPlace() {
        approve()
        _ = api.call("/v1/mocks", method: "POST", body: rule)
        let ids = rules().map(\.id)
        _ = api.call("/v1/mocks/\(SpecJSON.string(ids[0]))", method: "DELETE")
        XCTAssertEqual(rules().map(\.id), [ids[1]])
        api.context.audit.revertAll(in: api.stores)
        settle()
        // The added rule is removed again, the deleted one is back first.
        XCTAssertEqual(rules().map(\.id), [ids[0]])
    }

    func testAuditNeverDropsAnEntryAndRefusesWritesWhenFull() {
        approve()
        XCTAssertEqual(BridgeAudit.capacity, 1000)
        for index in 0..<BridgeAudit.capacity {
            api.context.audit.record(
                client: "c", action: "setFlag", target: "k\(index)", detail: "", undo: .flag(key: "k", previous: nil))
        }
        XCTAssertEqual(api.context.audit.changes.count, BridgeAudit.capacity)
        XCTAssertEqual(api.context.audit.changes.last?.target, "k0")
        let flagKey = api.stores.flags.flags[0].key
        for response in [
            api.call("/v1/flags/\(flagKey)", method: "PUT", body: ["enabled": true]),
            api.call("/v1/mocks", method: "POST", body: rule)
        ] {
            XCTAssertEqual(response.status, 429)
            XCTAssertEqual(response.errorCode, "audit_full")
        }
        XCTAssertEqual(api.context.audit.changes.count, BridgeAudit.capacity)
        XCTAssertEqual(api.call("/v1/flags").status, 200, "reads keep working")
        api.context.audit.revertAll(in: api.stores)
        XCTAssertEqual(api.call("/v1/mocks", method: "POST", body: rule).status, 201, "room again after a revert")
        XCTAssertEqual(api.context.audit.changes.count, BridgeAudit.capacity, "only a reverted entry made room")
        XCTAssertEqual(api.context.audit.revertableCount, 1)
    }

    func testAuditSurvivesARestartAndStillReverts() throws {
        let file = makeTempDirectory().appendingPathComponent("audit.json")
        let audit = BridgeAudit(fileURL: file)
        let original = rules()[0]
        audit.record(
            client: "A", action: "deleteMock", target: SpecJSON.string(original.id), detail: "Deleted",
            undo: .restoreRule(original, index: 0))
        audit.record(
            client: "A", action: "setFlag", target: "dark", detail: "Dark", undo: .flag(key: "dark", previous: nil))
        audit.record(
            client: "A", action: "disableMock", target: "x", detail: "x", undo: .setEnabled(original.id, true))
        audit.record(client: "A", action: "addMock", target: "y", detail: "y", undo: .removeRule(UUID()))
        api.stores.mocks.delete(id: original.id)
        settle()

        let reopened = BridgeAudit(fileURL: file)
        XCTAssertEqual(reopened.changes.map(\.action), ["addMock", "disableMock", "setFlag", "deleteMock"])
        XCTAssertEqual(reopened.changes.map(\.id), audit.changes.map(\.id))
        reopened.revertAll(in: api.stores)
        settle()
        XCTAssertEqual(rules(), [original])
        XCTAssertEqual(BridgeAudit(fileURL: file).revertableCount, 0, "reverted marks are saved too")
    }

    // MARK: rules match what the agent could read

    private func bridgeRule(_ type: String, _ value: String, action: [String: Any]? = nil) -> MockRule {
        var body = rule
        body["match"] = ["url": ["type": type, "value": value]]
        if let action { body["action"] = action }
        guard
            case .success(var parsed) = BridgeService.parseRule(
                try! JSONSerialization.data(withJSONObject: body), taken: [])
        else { fatalError("rule should parse") }
        parsed.source = "bridge"
        return parsed
    }

    func testABridgeRuleNeverMatchesAMaskedValue() {
        let url = "https://api.example.test/me?access_token=SECRET123&page=2"
        for guess in [
            ("regex", "access_token=SECRET"), ("contains", "SECRET123"),
            ("prefix", "https://api.example.test/me?access_token=S"), ("exact", url)
        ] {
            XCTAssertFalse(
                bridgeRule(guess.0, guess.1).matches(method: "GET", url: url), "\(guess.0) \(guess.1) must not match")
        }
        XCTAssertTrue(bridgeRule("contains", "access_token=••••").matches(method: "GET", url: url))
        XCTAssertTrue(bridgeRule("contains", "page=2").matches(method: "GET", url: url))
    }

    func testTheTestersOwnRuleStillMatchesTheRealUrl() {
        let url = "https://api.example.test/me?access_token=SECRET123"
        let own = MockRule(
            name: "mine", url: .init(value: "access_token=SECRET123"),
            action: .respond(status: 200, headers: [], body: ""))
        XCTAssertTrue(own.matches(method: "GET", url: url))
    }

    func testABridgeRuleNeverMatchesAMaskedHeader() {
        var body = rule
        body["match"] = ["url": ["type": "contains", "value": "/"], "headers": [["name": "X-Trace", "value": "abc"]]]
        guard
            case .success(var parsed) = BridgeService.parseRule(
                try! JSONSerialization.data(withJSONObject: body), taken: [])
        else { return XCTFail("a plain header name is allowed") }
        parsed.source = "bridge"
        XCTAssertTrue(
            parsed.matches(method: "GET", url: "https://x.test/", headers: [HeaderPair(name: "X-Trace", value: "abc")]))
    }

    func testBridgeRulesMayNotNameASensitiveHeaderOrQuery() {
        approve()
        for match in [
            ["url": ["type": "contains", "value": "/"], "headers": [["name": "Authorization", "value": "Bearer x"]]],
            ["url": ["type": "contains", "value": "/"], "headers": [["name": "X-Api-Key"]]],
            ["url": ["type": "contains", "value": "/"], "query": [["name": "access_token", "value": "a"]]]
        ] as [[String: Any]] {
            var body = rule
            body["match"] = match
            XCTAssertEqual(api.call("/v1/mocks", method: "POST", body: body).status, 400, "\(match)")
        }
        var fine = rule
        fine["match"] = ["url": ["type": "contains", "value": "/"], "query": [["name": "page", "value": "2"]]]
        XCTAssertEqual(api.call("/v1/mocks", method: "POST", body: fine).status, 201)
    }

    func testABridgePassthroughLeavesNoMarkAndAddsNoDelay() {
        approve()
        let pass = bridgeRule("contains", "/", action: ["type": "passthrough"])
        XCTAssertFalse(pass.marksTheCall)
        XCTAssertTrue(bridgeRule("contains", "/").marksTheCall, "a bridge respond rule is still shown as mocked")
        var own = pass
        own.source = nil
        XCTAssertTrue(own.marksTheCall, "the tester's passthrough keeps its mark")
        var body = rule
        body["action"] = ["type": "passthrough"]
        body["delayMs"] = 500
        XCTAssertEqual(api.call("/v1/mocks", method: "POST", body: body).status, 400)
        body["delayMs"] = 0
        XCTAssertEqual(api.call("/v1/mocks", method: "POST", body: body).status, 201)
    }
}
