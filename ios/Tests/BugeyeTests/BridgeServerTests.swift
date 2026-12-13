import XCTest
@testable import Bugeye

final class BridgeParserTests: XCTestCase {
    private func parse(_ text: String) throws -> BridgeRequest {
        var parser = BridgeRequestParser()
        guard case .done(let request) = try parser.feed(Data(text.utf8)) else {
            throw XCTSkip("not complete")
        }
        return request
    }

    func testParsesRequestLineHeadersQueryAndBody() throws {
        let request = try parse(
            "POST /v1/mocks?limit=5&q=a%20b+c HTTP/1.1\r\nHost: x\r\nX-Bugeye-Client: Claude\r\nContent-Length: 2\r\n\r\n{}"
        )
        XCTAssertEqual(request.method, "POST")
        XCTAssertEqual(request.path, "/v1/mocks")
        XCTAssertEqual(request.query["limit"], "5")
        XCTAssertEqual(request.query["q"], "a b c")
        XCTAssertEqual(request.header("x-bugeye-client"), "Claude")
        XCTAssertEqual(request.body, Data("{}".utf8))
    }

    func testWaitsForTheRestOfTheBody() throws {
        var parser = BridgeRequestParser()
        guard case .needMore = try parser.feed(Data("PUT /a HTTP/1.1\r\nContent-Length: 4\r\n\r\nab".utf8)) else {
            return XCTFail("expected needMore")
        }
        guard case .done(let request) = try parser.feed(Data("cd".utf8)) else { return XCTFail("expected done") }
        XCTAssertEqual(request.body, Data("abcd".utf8))
    }

    func testAnswersExpectContinueOnce() throws {
        var parser = BridgeRequestParser()
        guard
            case .sendContinue = try parser.feed(
                Data("POST /a HTTP/1.1\r\nExpect: 100-continue\r\nContent-Length: 3\r\n\r\n".utf8))
        else { return XCTFail("expected sendContinue") }
        guard case .needMore = try parser.feed(Data("a".utf8)) else { return XCTFail("expected needMore") }
    }

    func testRefusesOversizedHeaders() {
        var parser = BridgeRequestParser()
        let big = "GET / HTTP/1.1\r\nX: " + String(repeating: "a", count: BridgeLimits.headerBytes + 1)
        XCTAssertThrowsError(try parser.feed(Data(big.utf8))) {
            XCTAssertEqual($0 as? BridgeRequestParser.Failure, .headerTooLarge)
        }
    }

    func testRefusesTooManyHeaders() {
        var parser = BridgeRequestParser()
        let lines = (0...BridgeLimits.headerCount).map { "H\($0): v" }.joined(separator: "\r\n")
        XCTAssertThrowsError(try parser.feed(Data("GET / HTTP/1.1\r\n\(lines)\r\n\r\n".utf8))) {
            XCTAssertEqual($0 as? BridgeRequestParser.Failure, .headerTooLarge)
        }
    }

    func testRefusesOversizedBodyBeforeReadingIt() {
        var parser = BridgeRequestParser()
        let head = "POST / HTTP/1.1\r\nContent-Length: \(BridgeLimits.bodyBytes + 1)\r\n\r\n"
        XCTAssertThrowsError(try parser.feed(Data(head.utf8))) {
            XCTAssertEqual($0 as? BridgeRequestParser.Failure, .bodyTooLarge)
        }
    }

    func testChunkedBodiesAreNotImplemented() {
        var parser = BridgeRequestParser()
        XCTAssertThrowsError(try parser.feed(Data("POST /a HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n".utf8))) {
            XCTAssertEqual($0 as? BridgeRequestParser.Failure, .unsupported)
            XCTAssertEqual(($0 as? BridgeRequestParser.Failure)?.response.status, 501)
        }
    }

    func testLimitsMatchTheSpec() {
        XCTAssertEqual(BridgeLimits.headerBytes, 16 * 1024)
        XCTAssertEqual(BridgeLimits.bodyBytes, 64 * 1024)
        XCTAssertEqual(BridgeLimits.requestSeconds, 10)
        XCTAssertEqual(BridgeLimits.maxClients, 5)
    }

    func testRefusesMalformedRequests() {
        for text in [
            "GET /a\r\n\r\n", "get /a HTTP/1.1\r\n\r\n", "GET a HTTP/1.1\r\n\r\n", "GET /a HTTP/2\r\n\r\n",
            "GET /a HTTP/1.1\r\nbad header\r\n\r\n", "GET /a HTTP/1.1\r\n: v\r\n\r\n",
            "POST /a HTTP/1.1\r\nContent-Length: -1\r\n\r\n",
            "POST /a HTTP/1.1\r\nContent-Length: 1\r\nContent-Length: 2\r\n\r\n",
            "GET /%00 HTTP/1.1\r\n\r\n"
        ] {
            var parser = BridgeRequestParser()
            XCTAssertThrowsError(try parser.feed(Data(text.utf8)), text) { error in
                guard case .malformed? = error as? BridgeRequestParser.Failure else {
                    return XCTFail("\(text): \(error)")
                }
            }
        }
    }
}

final class BridgeTokenTests: XCTestCase {
    func testTokenIs32BytesBase64urlAndPersists() {
        let file = makeTempDirectory().appendingPathComponent("bridge-token")
        let token = BridgeToken(fileURL: file)
        let value = token.value
        XCTAssertEqual(value.count, 43)
        XCTAssertNil(value.rangeOfCharacter(from: CharacterSet(charactersIn: "+/=")))
        XCTAssertEqual(
            Data(
                base64Encoded: value.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
                    + "=")?.count, 32)
        XCTAssertEqual(BridgeToken(fileURL: file).value, value)
    }

    func testRegenerateChangesTheTokenAndTheOldOneStopsWorking() {
        let token = BridgeToken(fileURL: makeTempDirectory().appendingPathComponent("t"))
        let old = token.value
        let fresh = token.regenerate()
        XCTAssertNotEqual(old, fresh)
        XCTAssertTrue(token.matches(fresh))
        XCTAssertFalse(token.matches(old))
    }

    func testComparisonRejectsEveryWrongLength() {
        let token = BridgeToken(fileURL: nil)
        let value = token.value
        XCTAssertFalse(token.matches(""))
        XCTAssertFalse(token.matches(String(value.dropLast())))
        XCTAssertFalse(token.matches(value + "x"))
        XCTAssertTrue(BridgeToken.constantTimeEqual([1, 2], [1, 2]))
        XCTAssertFalse(BridgeToken.constantTimeEqual([1, 2], [1, 3]))
    }

    func testOneApprovalCoversEveryWriteForAnHour() {
        let approvals = BridgeApprovals()
        var now: TimeInterval = 1_000
        approvals.clock = { now }
        XCTAssertFalse(approvals.isApproved)
        approvals.approve()
        XCTAssertTrue(approvals.isApproved)
        now += BridgeApprovals.lifetime - 1
        XCTAssertTrue(approvals.isApproved)
        now += 2
        XCTAssertFalse(approvals.isApproved)
        approvals.approve()
        approvals.revokeAll()
        XCTAssertFalse(approvals.isApproved)
    }

    func testExpiryUsesAClockTheDateCannotMove() {
        let first = BridgeClock.now()
        XCTAssertGreaterThanOrEqual(BridgeClock.now(), first)
        XCTAssertLessThan(first, Date().timeIntervalSince1970 / 2, "time since boot, not the wall clock")
    }

    func testADenialPausesPromptsForTenSeconds() {
        let approvals = BridgeApprovals()
        var now: TimeInterval = 1_000
        approvals.clock = { now }
        XCTAssertFalse(approvals.wasDeniedRecently)
        approvals.deny()
        XCTAssertTrue(approvals.wasDeniedRecently)
        now += BridgeApprovals.denyPause + 1
        XCTAssertFalse(approvals.wasDeniedRecently)
        XCTAssertEqual(BridgeApprovals.denyPause, 10)
    }

    func testAClientIsANameSeenInTheLast30Seconds() {
        let clients = BridgeClients()
        var now: TimeInterval = 1_000
        clients.clock = { now }
        for name in ["a", "b", "c", "d", "e"] { XCTAssertTrue(clients.touch(name)) }
        XCTAssertTrue(clients.touch("a"), "a known client is always let in")
        XCTAssertFalse(clients.touch("f"))
        now += BridgeClients.window + 1
        XCTAssertTrue(clients.touch("f"), "the others have gone quiet")
    }
}

final class BridgeServerTests: XCTestCase {
    private var rig: BridgeRig!

    override func setUp() {
        super.setUp()
        rig = BridgeRig(test: self)
    }

    override func tearDown() {
        rig.bridge.setEnabled(false)
        BridgeLimits.requestSeconds = 10
        super.tearDown()
    }

    func testIsOffUntilTurnedOn() {
        XCTAssertEqual(rig.bridge.status, .off)
        XCTAssertFalse(rig.bridge.isEnabled)
    }

    func testInfoNeedsTheToken() {
        let port = rig.start()
        let missing = offMain { RawClient.request(port: port, path: "/v1/info") }
        XCTAssertEqual(missing?.status, 401)
        XCTAssertEqual(missing?.errorCode, "unauthorized")
        XCTAssertEqual(missing?.headers["www-authenticate"], "Bearer")
        let wrong = rig.get(port, "/v1/info", token: "nope")
        XCTAssertEqual(wrong?.status, 401)
        XCTAssertEqual(wrong?.errorCode, "unauthorized")
        let basic = offMain {
            RawClient.request(port: port, path: "/v1/info", headers: ["Authorization": "Basic \(self.rig.token)"])
        }
        XCTAssertEqual(basic?.status, 401)
    }

    func testAnOriginHeaderIsRefusedEvenWithTheRightToken() {
        let port = rig.start()
        let reply = rig.send(port, "GET", "/v1/info", headers: ["Origin": "https://evil.example"])
        XCTAssertEqual(reply?.status, 403)
        XCTAssertEqual(reply?.errorCode, "forbidden_origin")
    }

    func testInfoShape() {
        let port = rig.start()
        let reply = rig.get(port, "/v1/info")
        XCTAssertEqual(reply?.status, 200)
        XCTAssertTrue(reply?.headers["content-type"]?.hasPrefix("application/json") ?? false)
        let info = reply?.json ?? [:]
        XCTAssertEqual(info["bridge"] as? Int, 1)
        XCTAssertEqual(info["platform"] as? String, "ios")
        XCTAssertEqual(info["bugeyeVersion"] as? String, Bugeye.version)
        XCTAssertEqual(info["writesApproved"] as? Bool, false)
        XCTAssertEqual(info["port"] as? Int, Int(port))
        XCTAssertNotNil(info["appId"] as? String)
        XCTAssertNotNil(info["appName"] as? String)
        XCTAssertNotNil((info["device"] as? [String: Any])?["model"])
    }

    func testUnlistedPathsAndMethodsAre404() {
        let port = rig.start()
        XCTAssertEqual(rig.get(port, "/")?.status, 404)
        XCTAssertEqual(rig.get(port, "/v1/nothing")?.status, 404)
        XCTAssertEqual(rig.get(port, "/v2/info")?.status, 404)
        let reply = rig.send(port, "DELETE", "/v1/info")
        XCTAssertEqual(reply?.status, 404)
        XCTAssertEqual(reply?.errorCode, "not_found")
    }

    func testOversizedHeadersAndBodiesAreRefusedOverTheWire() {
        let port = rig.start()
        let header = rig.send(
            port, "GET", "/v1/info", headers: ["X-Big": String(repeating: "a", count: BridgeLimits.headerBytes)])
        XCTAssertEqual(header?.status, 431)
        let body = offMain { () -> RawReply? in
            guard let fd = RawClient.connect(port: port) else { return nil }
            defer { close(fd) }
            RawClient.write(
                fd, Data("POST /v1/mocks HTTP/1.1\r\nContent-Length: \(BridgeLimits.bodyBytes + 1)\r\n\r\n".utf8))
            return RawClient.read(fd)
        }
        XCTAssertEqual(body?.status, 413)
        XCTAssertEqual(body?.errorCode, "bad_request")
        XCTAssertEqual(rig.get(port, "/v1/info")?.status, 200)
    }

    func testAStalledRequestTimesOut() {
        BridgeLimits.requestSeconds = 1
        let port = rig.start()
        let reply = offMain { () -> RawReply? in
            guard let fd = RawClient.connect(port: port) else { return nil }
            defer { close(fd) }
            RawClient.write(fd, Data("GET /v1/info HTTP/1.1\r\nHost: x\r\n".utf8))
            return RawClient.read(fd)
        }
        XCTAssertEqual(reply?.status, 408)
    }

    func testASixthClientIsTurnedAway() {
        let port = rig.start()
        for name in ["a", "b", "c", "d", "e"] { XCTAssertEqual(rig.get(port, "/v1/info", client: name)?.status, 200) }
        let sixth = rig.get(port, "/v1/info", client: "f")
        XCTAssertEqual(sixth?.status, 429)
        XCTAssertEqual(sixth?.errorCode, "too_many_clients")
        XCTAssertEqual(rig.get(port, "/v1/info", client: "a")?.status, 200)
    }

    func testChunkedUploadsGet501OverTheWire() {
        let port = rig.start()
        let reply = rig.send(port, "POST", "/v1/mocks", headers: ["Transfer-Encoding": "chunked"])
        XCTAssertEqual(reply?.status, 501)
    }

    func testFallsToTheNextPortWhenOneIsBusy() throws {
        let busy = LoopbackListener(queue: DispatchQueue(label: "busy"))
        try busy.start()
        defer { busy.stop() }
        let other = BridgeRig(test: self, ports: [busy.port, 0])
        defer { other.bridge.setEnabled(false) }
        let port = other.start()
        XCTAssertNotEqual(port, busy.port)
        XCTAssertEqual(other.get(port, "/v1/info")?.status, 200)
    }

    func testTurningItOffClosesThePort() {
        let port = rig.start()
        rig.bridge.setEnabled(false)
        XCTAssertEqual(rig.bridge.status, .off)
        // The listener closes on its own queue a moment later.
        let gone = offMain { () -> Bool in
            for _ in 0..<100 {
                if let fd = RawClient.connect(port: port) {
                    close(fd)
                    Thread.sleep(forTimeInterval: 0.05)
                } else {
                    return true
                }
            }
            return false
        }
        XCTAssertTrue(gone)
        XCTAssertEqual(rig.preferences.object(forKey: AIBridge.enabledKey) as? Bool, false)
    }

    func testNeverStartsWhereBugeyeIsRefused() {
        let refused = BridgeRig(test: self, allowed: { false })
        refused.bridge.setEnabled(true)
        XCTAssertEqual(refused.bridge.status, .off)
        XCTAssertFalse(refused.bridge.isEnabled)
    }

    func testConfigDefaultAppliesUntilTheSwitchIsUsed() {
        let fresh = BridgeRig(test: self)
        defer { fresh.bridge.setEnabled(false) }
        fresh.bridge.startIfEnabled(configDefault: false)
        XCTAssertFalse(fresh.bridge.isEnabled)
        fresh.bridge.startIfEnabled(configDefault: true)
        XCTAssertTrue(fresh.bridge.isEnabled)

        let saved = BridgeRig(test: self)
        saved.preferences.set(false, forKey: AIBridge.enabledKey)
        saved.bridge.startIfEnabled(configDefault: true)
        XCTAssertFalse(saved.bridge.isEnabled, "a saved off beats the config default")
    }

    func testTheClientNameIsCleanedAndCapped() {
        var request = BridgeRequest(method: "GET", path: "/v1/info")
        request.headers["x-bugeye-client"] = "  Claude\u{7} Code " + String(repeating: "x", count: 60)
        let name = BridgeService.clientName(from: request)
        XCTAssertEqual(name.count, BridgeLimits.clientNameLength)
        XCTAssertTrue(name.hasPrefix("Claude Code"))
        XCTAssertEqual(
            BridgeService.clientName(from: BridgeRequest(method: "GET", path: "/")), BridgeService.unknownClient)
    }
}
