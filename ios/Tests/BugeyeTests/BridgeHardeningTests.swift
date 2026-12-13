import CryptoKit
import XCTest

@testable import Bugeye

final class BridgeHardeningTests: XCTestCase {
    private var api: BridgeHarness!

    override func setUp() {
        super.setUp()
        api = BridgeHarness(test: self)
    }

    private let nonce = String(repeating: "ab", count: 16)

    private func proof(of token: String, _ nonce: String) -> String {
        HMAC<SHA256>.authenticationCode(for: Data(nonce.utf8), using: SymmetricKey(data: Data(token.utf8)))
            .map { String(format: "%02x", $0) }.joined()
    }

    // MARK: hello

    func testHelloProvesTheTokenWithoutSendingIt() {
        let response = api.call("/v1/hello", query: ["nonce": nonce], client: nil, token: nil)
        XCTAssertEqual(response.status, 200)
        let body = api.json(response)
        XCTAssertEqual(body["bridge"] as? Int, 1)
        XCTAssertEqual(body["proof"] as? String, proof(of: api.bearer, nonce))
        XCTAssertFalse(String(decoding: response.body, as: UTF8.self).contains(api.bearer))
    }

    func testHelloNeedsALongHexNonce() {
        for bad in ["", "abcd", String(repeating: "zz", count: 16), String(repeating: "a", count: 300)] {
            let response = api.call("/v1/hello", query: ["nonce": bad], client: nil, token: nil)
            XCTAssertEqual(response.status, 400, bad)
            XCTAssertEqual(response.errorCode, "bad_request")
        }
    }

    func testHelloDoesNotCountAsAClient() {
        for index in 0..<8 {
            let response = api.call(
                "/v1/hello", query: ["nonce": nonce], client: "c\(index)", token: nil)
            XCTAssertEqual(response.status, 200)
        }
    }

    // MARK: host

    func testOnlyLoopbackIpAndLocalHostsAreServed() {
        for host in [
            "127.0.0.1:47831", "localhost", "localhost:47831", "[::1]:47831", "192.168.1.20:47832", "iphone.local",
            "iPhone.local:47831"
        ] {
            XCTAssertEqual(api.call("/v1/info", headers: ["host": host]).status, 200, host)
        }
        for host in ["evil.example", "evil.example:47831", "localhost.evil.example", ".local", "a:b:c", "127.0.0.1:x"] {
            let response = api.call("/v1/info", headers: ["host": host])
            XCTAssertEqual(response.status, 400, host)
            XCTAssertEqual(response.errorCode, "bad_request", host)
        }
        let hello = api.call(
            "/v1/hello", query: ["nonce": nonce], client: nil, token: nil, headers: ["host": "evil.example"])
        XCTAssertEqual(hello.status, 400)
    }

    // MARK: device is read-only

    func testOnTheLocalNetworkEveryWriteIsRefusedWithoutAPrompt() {
        var prompts: [String] = []
        api.context.requestApproval = { prompts.append($0) }
        api.stores.flags.register([Flag(key: "dark", title: "Dark", defaultEnabled: true)])
        api.context.writesAllowed = { false }
        api.context.approvals.approve()
        let flagKey = "dark"
        let rule: [String: Any] = [
            "name": "r", "match": ["url": ["type": "contains", "value": "/"]],
            "action": ["type": "respond", "status": 200]
        ]
        for response in [
            api.call("/v1/flags/\(flagKey)", method: "PUT", body: ["enabled": true]),
            api.call("/v1/mocks", method: "POST", body: rule),
            api.call("/v1/mocks/\(UUID().uuidString)", method: "PATCH", body: ["enabled": false]),
            api.call("/v1/mocks/\(UUID().uuidString)", method: "DELETE")
        ] {
            XCTAssertEqual(response.status, 403)
            XCTAssertEqual(response.errorCode, "writes_disabled")
        }
        XCTAssertEqual(prompts, [])
        XCTAssertEqual(api.call("/v1/flags").status, 200, "reads still work")
        XCTAssertEqual(api.json(api.call("/v1/info"))["writesApproved"] as? Bool, false)
    }

    func testOnlyTheSimulatorBridgeMayWrite() {
        let make = { (loopback: Bool) in
            AIBridge(
                preferences: self.makeDefaults(),
                tokenFile: self.makeTempDirectory().appendingPathComponent("t"),
                auditFile: self.makeTempDirectory().appendingPathComponent("a.json"),
                loopbackOnly: loopback, ports: [0], isAllowed: { true })
        }
        XCTAssertTrue(make(true).context.writesAllowed())
        XCTAssertFalse(make(false).context.writesAllowed())
    }
}
