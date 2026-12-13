import Darwin
import XCTest
@testable import Bugeye

/// A bare TCP client, so tests can send malformed and slow requests.
struct RawReply {
    var status: Int
    var headers: [String: String]
    var body: Data

    var json: [String: Any] { (try? JSONSerialization.jsonObject(with: body)) as? [String: Any] ?? [:] }
    var errorCode: String? { (json["error"] as? [String: Any])?["code"] as? String }
}

enum RawClient {
    static func connect(port: UInt16) -> Int32? {
        let fd = socket(AF_INET, SOCK_STREAM, 0)
        guard fd >= 0 else { return nil }
        var address = sockaddr_in()
        address.sin_family = sa_family_t(AF_INET)
        address.sin_port = port.bigEndian
        address.sin_addr.s_addr = inet_addr("127.0.0.1")
        let result = withUnsafePointer(to: &address) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                Darwin.connect(fd, $0, socklen_t(MemoryLayout<sockaddr_in>.size))
            }
        }
        guard result == 0 else {
            close(fd)
            return nil
        }
        var timeout = timeval(tv_sec: 15, tv_usec: 0)
        setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &timeout, socklen_t(MemoryLayout<timeval>.size))
        return fd
    }

    static func write(_ fd: Int32, _ data: Data) {
        data.withUnsafeBytes { raw in _ = Darwin.send(fd, raw.baseAddress, raw.count, 0) }
    }

    /// Reads until the server closes.
    static func read(_ fd: Int32) -> RawReply? {
        var all = Data()
        var buffer = [UInt8](repeating: 0, count: 64 * 1024)
        while true {
            let count = recv(fd, &buffer, buffer.count, 0)
            if count <= 0 { break }
            all.append(contentsOf: buffer[0..<count])
        }
        return parse(all)
    }

    static func parse(_ data: Data) -> RawReply? {
        guard let split = data.range(of: Data("\r\n\r\n".utf8)),
            let head = String(data: data[..<split.lowerBound], encoding: .utf8)
        else { return nil }
        var lines = head.components(separatedBy: "\r\n")
        let status = lines.removeFirst().split(separator: " ").dropFirst().first.flatMap { Int($0) } ?? 0
        var headers: [String: String] = [:]
        for line in lines {
            guard let colon = line.firstIndex(of: ":") else { continue }
            headers[line[..<colon].lowercased()] = line[line.index(after: colon)...].trimmingCharacters(
                in: .whitespaces)
        }
        return RawReply(status: status, headers: headers, body: Data(data[split.upperBound...]))
    }

    static func request(
        port: UInt16, method: String = "GET", path: String, headers: [String: String] = [:], body: Data? = nil
    ) -> RawReply? {
        guard let fd = connect(port: port) else { return nil }
        defer { close(fd) }
        var head = "\(method) \(path) HTTP/1.1\r\nHost: 127.0.0.1\r\n"
        for (name, value) in headers { head += "\(name): \(value)\r\n" }
        if let body { head += "Content-Length: \(body.count)\r\n" }
        head += "\r\n"
        write(fd, Data(head.utf8) + (body ?? Data()))
        return read(fd)
    }
}

extension XCTestCase {
    /// Runs blocking socket work off the main thread, which the bridge needs free to answer.
    func offMain<T>(_ work: @escaping () -> T) -> T {
        let done = expectation(description: "off main")
        var result: T?
        DispatchQueue.global().async {
            result = work()
            done.fulfill()
        }
        wait(for: [done], timeout: 60)
        return result!
    }
}

/// A bridge on a loopback port of its own, with its own token file and settings.
final class BridgeRig {
    let bridge: AIBridge
    let preferences: UserDefaults
    unowned let test: XCTestCase
    var token: String { bridge.token.value }

    init(test: XCTestCase, ports: [UInt16] = [0], allowed: @escaping () -> Bool = { true }) {
        self.test = test
        preferences = test.makeDefaults()
        bridge = AIBridge(
            preferences: preferences,
            tokenFile: test.makeTempDirectory().appendingPathComponent("bridge-token"),
            auditFile: test.makeTempDirectory().appendingPathComponent("bridge-audit.json"),
            loopbackOnly: true, ports: ports, isAllowed: allowed)
    }

    /// Turns it on and waits for the port.
    @discardableResult
    func start(file: StaticString = #filePath, line: UInt = #line) -> UInt16 {
        bridge.setEnabled(true)
        let deadline = Date().addingTimeInterval(20)
        while Date() < deadline {
            if case .running(let port) = bridge.status { return port }
            RunLoop.current.run(until: Date().addingTimeInterval(0.02))
        }
        XCTFail("bridge never started: \(bridge.status)", file: file, line: line)
        return 0
    }

    func get(_ port: UInt16, _ path: String, token: String? = nil, client: String? = nil) -> RawReply? {
        var headers = ["Authorization": "Bearer \(token ?? self.token)"]
        if let client { headers["X-Bugeye-Client"] = client }
        return test.offMain { RawClient.request(port: port, path: path, headers: headers) }
    }

    func send(
        _ port: UInt16, _ method: String, _ path: String, headers: [String: String] = [:], body: Data? = nil,
        client: String? = nil
    ) -> RawReply? {
        var all = ["Authorization": "Bearer \(token)"].merging(headers) { $1 }
        if let client { all["X-Bugeye-Client"] = client }
        return test.offMain { RawClient.request(port: port, method: method, path: path, headers: all, body: body) }
    }
}

/// Calls the service directly, with stores of its own, and fills them from the export fixtures.
final class BridgeHarness {
    let context: BridgeContext
    let service: BridgeService
    unowned let test: XCTestCase
    static let valid = "<valid>"

    init(test: XCTestCase) {
        self.test = test
        let directory = test.makeTempDirectory()
        context = BridgeContext(token: BridgeToken(fileURL: directory.appendingPathComponent("token")))
        context.stores = BridgeStores(
            traffic: TrafficLog(), events: EventLog(), sdkEvents: SdkEventLog(),
            crashes: CrashLog(fileURL: directory.appendingPathComponent("crashes.jsonl")),
            flags: FlagBoard(fileURL: directory.appendingPathComponent("flags.json")),
            mocks: MockBook(fileURL: directory.appendingPathComponent("mocks.json")))
        service = BridgeService(context: context)
    }

    var bearer: String { context.token.value }
    var stores: BridgeStores { context.stores }

    /// Puts the export fixtures into the stores, the way the app would have recorded them.
    func fill(with snapshot: SessionSnapshot = ExportFixtures.snapshot()) {
        for call in snapshot.exchanges.reversed() { stores.traffic.insert(call) }
        for event in snapshot.events {
            if event.isFromApp { stores.events.insert(event) } else { stores.sdkEvents.insert(event) }
        }
        for crash in snapshot.crashes.reversed() { stores.crashes.record(crash) }
        stores.mocks.append(snapshot.mockRules)
        context.snapshot = { snapshot }
        test.settle()
    }

    @discardableResult
    func call(
        _ path: String, method: String = "GET", query: [String: String] = [:], body: Any? = nil,
        client: String? = "Test client", token: String? = BridgeHarness.valid, headers: [String: String] = [:]
    ) -> BridgeResponse {
        var request = BridgeRequest(method: method, path: path, query: query)
        request.headers = headers
        if let token { request.headers["authorization"] = "Bearer \(token == Self.valid ? bearer : token)" }
        if let client { request.headers["x-bugeye-client"] = client }
        if let body { request.body = (try? JSONSerialization.data(withJSONObject: body)) ?? Data() }
        let done = test.expectation(description: "reply \(path)")
        var result: BridgeResponse?
        service.handle(request) {
            result = $0
            done.fulfill()
        }
        test.wait(for: [done], timeout: 30)
        return result!
    }

    func json(_ response: BridgeResponse) -> [String: Any] {
        (try? JSONSerialization.jsonObject(with: response.body)) as? [String: Any] ?? [:]
    }

    func items(_ response: BridgeResponse) -> [[String: Any]] { json(response)["items"] as? [[String: Any]] ?? [] }
}

extension BridgeResponse {
    var errorCode: String? {
        ((try? JSONSerialization.jsonObject(with: body)) as? [String: Any]).flatMap {
            ($0["error"] as? [String: Any])?["code"] as? String
        }
    }
}
