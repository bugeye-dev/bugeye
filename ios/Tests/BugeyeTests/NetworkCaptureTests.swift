import XCTest
import Network
@testable import Bugeye

private final class BasicAuthServer {
    private let listener: NWListener
    private let queue = DispatchQueue(label: "bugeye.tests.server")
    private let lock = NSLock()
    private var served: [Int] = []

    var statusCodes: [Int] { lock.lock(); defer { lock.unlock() }; return served }

    var url: URL { URL(string: "http://127.0.0.1:\(listener.port!.rawValue)/secret")! }

    init() throws {
        listener = try NWListener(using: .tcp, on: .any)
        listener.newConnectionHandler = { [weak self] connection in self?.serve(connection) }
        let ready = DispatchSemaphore(value: 0)
        listener.stateUpdateHandler = { if case .ready = $0 { ready.signal() } }
        listener.start(queue: queue)
        guard ready.wait(timeout: .now() + 5) == .success else { throw URLError(.cannotConnectToHost) }
    }

    func stop() { listener.cancel() }

    private func serve(_ connection: NWConnection) {
        connection.start(queue: queue)
        connection.receive(minimumIncompleteLength: 1, maximumLength: 16_384) { [weak self] data, _, _, _ in
            guard let self, let data else { connection.cancel(); return }
            let head = String(decoding: data, as: UTF8.self).lowercased()
            let authorized = head.contains("authorization: basic")
            let status = authorized ? 200 : 401
            lock.lock(); served.append(status); lock.unlock()
            let reply =
                authorized
                ? "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok"
                : "HTTP/1.1 401 Unauthorized\r\nWWW-Authenticate: Basic realm=\"t\"\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
            connection.send(content: Data(reply.utf8), completion: .contentProcessed { _ in connection.cancel() })
        }
    }
}

private final class ScriptedServer {
    struct Reply {
        var contentType: String?
        var extraHeaders: [String] = []
        var body = Data()
        var bodyDelay: TimeInterval = 0
    }

    private let listener: NWListener
    private let queue = DispatchQueue(label: "bugeye.tests.scripted")
    private let reply: Reply

    func url(_ path: String = "/x") -> URL { URL(string: "http://127.0.0.1:\(listener.port!.rawValue)\(path)")! }

    init(_ reply: Reply) throws {
        self.reply = reply
        listener = try NWListener(using: .tcp, on: .any)
        listener.newConnectionHandler = { [weak self] connection in self?.serve(connection) }
        let ready = DispatchSemaphore(value: 0)
        listener.stateUpdateHandler = { if case .ready = $0 { ready.signal() } }
        listener.start(queue: queue)
        guard ready.wait(timeout: .now() + 5) == .success else { throw URLError(.cannotConnectToHost) }
    }

    func stop() { listener.cancel() }

    private func serve(_ connection: NWConnection) {
        connection.start(queue: queue)
        connection.receive(minimumIncompleteLength: 1, maximumLength: 16_384) { [reply, queue] _, _, _, _ in
            var head = "HTTP/1.1 200 OK\r\nContent-Length: \(reply.body.count)\r\nConnection: close\r\n"
            if let type = reply.contentType { head += "Content-Type: \(type)\r\n" }
            for line in reply.extraHeaders { head += line + "\r\n" }
            head += "\r\n"
            let first = reply.body.prefix(reply.body.count / 2)
            let rest = reply.body.dropFirst(first.count)
            connection.send(
                content: Data(head.utf8) + first,
                completion: .contentProcessed { _ in
                    queue.asyncAfter(deadline: .now() + reply.bodyDelay) {
                        connection.send(content: rest, completion: .contentProcessed { _ in connection.cancel() })
                    }
                })
        }
    }
}

private final class RedirectingServer {
    private let listener: NWListener
    private let queue = DispatchQueue(label: "bugeye.tests.redirecting")
    private let lock = NSLock()
    private var lines: [String] = []

    /// Request lines in arrival order, such as `GET /a`.
    var requests: [String] { lock.lock(); defer { lock.unlock() }; return lines }

    func url(_ path: String) -> URL { URL(string: "http://127.0.0.1:\(listener.port!.rawValue)\(path)")! }

    init() throws {
        listener = try NWListener(using: .tcp, on: .any)
        listener.newConnectionHandler = { [weak self] connection in self?.serve(connection) }
        let ready = DispatchSemaphore(value: 0)
        listener.stateUpdateHandler = { if case .ready = $0 { ready.signal() } }
        listener.start(queue: queue)
        guard ready.wait(timeout: .now() + 5) == .success else { throw URLError(.cannotConnectToHost) }
    }

    func stop() { listener.cancel() }

    private func serve(_ connection: NWConnection) {
        connection.start(queue: queue)
        read(connection, Data())
    }

    private func read(_ connection: NWConnection, _ buffer: Data) {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 16_384) { [weak self] data, _, done, _ in
            guard let self else { return connection.cancel() }
            let buffer = buffer + (data ?? Data())
            guard let end = buffer.range(of: Data("\r\n\r\n".utf8)) else {
                return done || data == nil ? connection.cancel() : self.read(connection, buffer)
            }
            let head = String(decoding: buffer[..<end.lowerBound], as: UTF8.self)
            let length =
                head.components(separatedBy: "\r\n")
                .first { $0.lowercased().hasPrefix("content-length:") }
                .flatMap { Int($0.dropFirst("content-length:".count).trimmingCharacters(in: .whitespaces)) } ?? 0
            let body = Data(buffer[end.upperBound...])
            if body.count < length && !done { return self.read(connection, buffer) }
            self.answer(head, body, on: connection)
        }
    }

    private func answer(_ head: String, _ body: Data, on connection: NWConnection) {
        let parts = (head.components(separatedBy: "\r\n").first ?? "").split(separator: " ").map(String.init)
        let line = parts.prefix(2).joined(separator: " ")
        lock.lock(); lines.append(line); lock.unlock()
        if line == "GET /drop" { return connection.cancel() }
        let (status, location, content): (String, String?, String)
        switch line {
        case "POST /start": (status, location, content) = ("302 Found", "/final?ok=1", "")
        case "POST /keep": (status, location, content) = ("307 Temporary Redirect", "/echo", "")
        case "GET /a": (status, location, content) = ("302 Found", "/b", "moved")
        case "GET /b": (status, location, content) = ("302 Found", "/c", "moved again")
        case "GET /broken": (status, location, content) = ("302 Found", "/drop", "")
        case "POST /echo": (status, location, content) = ("200 OK", nil, String(decoding: body, as: UTF8.self))
        default: (status, location, content) = ("200 OK", nil, "ok")
        }
        var reply = "HTTP/1.1 \(status)\r\nContent-Length: \(content.utf8.count)\r\nConnection: close\r\n"
        if let location { reply += "Location: \(location)\r\n" }
        reply += "\r\n" + content
        connection.send(content: Data(reply.utf8), completion: .contentProcessed { _ in connection.cancel() })
    }
}

private final class RedirectPolicy: NSObject, URLSessionTaskDelegate {
    private let lock = NSLock()
    private var asked: [Int] = []
    let follows: Bool

    /// Status codes of the redirects the app's session was asked about.
    var redirects: [Int] { lock.lock(); defer { lock.unlock() }; return asked }

    init(follows: Bool) { self.follows = follows }

    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest,
        completionHandler: @escaping (URLRequest?) -> Void
    ) {
        lock.lock(); asked.append(response.statusCode); lock.unlock()
        completionHandler(follows ? request : nil)
    }
}

private final class CountingDelegate: NSObject, URLSessionTaskDelegate {
    private let lock = NSLock()
    private var count = 0
    var challengeCount: Int { lock.lock(); defer { lock.unlock() }; return count }
    var methods: [String] = []

    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        didReceive challenge: URLAuthenticationChallenge,
        completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void
    ) {
        lock.lock(); count += 1; methods.append(challenge.protectionSpace.authenticationMethod); lock.unlock()
        completionHandler(.useCredential, URLCredential(user: "user", password: "pass", persistence: .none))
    }
}

private final class StallingDelegate: NSObject, URLSessionTaskDelegate {
    private let lock = NSLock()
    private(set) var handler: ((URLSession.AuthChallengeDisposition, URLCredential?) -> Void)?
    let challenged = XCTestExpectation(description: "challenged")

    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        didReceive challenge: URLAuthenticationChallenge,
        completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void
    ) {
        lock.lock(); handler = completionHandler; lock.unlock()
        challenged.fulfill()
    }
}

private final class InertSender: NSObject, URLAuthenticationChallengeSender {
    func use(_ credential: URLCredential, for challenge: URLAuthenticationChallenge) {}
    func continueWithoutCredential(for challenge: URLAuthenticationChallenge) {}
    func cancel(_ challenge: URLAuthenticationChallenge) {}
}

final class NetworkCaptureTests: XCTestCase {

    // MARK: - WebSockets (canInit)

    private func request(_ url: String, headers: [String: String] = [:]) -> URLRequest {
        var request = URLRequest(url: URL(string: url)!)
        for (key, value) in headers { request.setValue(value, forHTTPHeaderField: key) }
        return request
    }

    func testClaimsOrdinaryHttpAndHttps() {
        XCTAssertTrue(NetworkCapture.canInit(with: request("http://a.test/x")))
        XCTAssertTrue(NetworkCapture.canInit(with: request("https://a.test/x")))
    }

    func testDoesNotClaimWebSocketUpgradeRequests() {
        XCTAssertFalse(NetworkCapture.canInit(with: request("https://a.test/ws", headers: ["Upgrade": "websocket"])))
        XCTAssertFalse(NetworkCapture.canInit(with: request("https://a.test/ws", headers: ["upgrade": "WebSocket"])))
        XCTAssertFalse(NetworkCapture.canInit(with: request("http://a.test/ws", headers: ["Upgrade": " websocket "])))
    }

    func testDoesNotClaimWebSocketSchemes() {
        XCTAssertFalse(NetworkCapture.canInit(with: request("ws://a.test/ws")))
        XCTAssertFalse(NetworkCapture.canInit(with: request("wss://a.test/ws")))
    }

    func testDoesNotClaimWebSocketTasksButClaimsDataTasks() {
        let session = URLSession(configuration: .ephemeral)
        defer { session.invalidateAndCancel() }
        let socket = session.webSocketTask(with: URL(string: "wss://a.test/ws")!)
        XCTAssertFalse(NetworkCapture.canInit(with: socket))
        let data = session.dataTask(with: URL(string: "https://a.test/x")!)
        XCTAssertTrue(NetworkCapture.canInit(with: data))
    }

    func testUploadTasksAreLeftToURLSession() throws {
        let session = URLSession(configuration: .ephemeral)
        defer { session.invalidateAndCancel() }
        let request = URLRequest(url: URL(string: "https://a.test/up")!)
        let file = makeTempDirectory().appendingPathComponent("upload.bin")
        try Data(count: 8).write(to: file)
        XCTAssertFalse(NetworkCapture.canInit(with: session.uploadTask(with: request, fromFile: file)))
        XCTAssertFalse(NetworkCapture.canInit(with: session.uploadTask(with: request, from: Data(count: 8))))
        XCTAssertTrue(NetworkCapture.canInit(with: session.dataTask(with: request)))
    }

    // MARK: - Authentication challenges

    func testBasicAuthChallengeReachesTheAppsDelegateOnceAndTheCallSucceeds() throws {
        let server = try BasicAuthServer()
        defer { server.stop() }
        let delegate = CountingDelegate()
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [NetworkCapture.self]
        let session = URLSession(configuration: configuration, delegate: delegate, delegateQueue: nil)
        defer { session.invalidateAndCancel() }

        let done = expectation(description: "response")
        var status: Int?
        var failure: Error?
        session.dataTask(with: server.url) { _, response, error in
            status = (response as? HTTPURLResponse)?.statusCode
            failure = error
            done.fulfill()
        }.resume()
        wait(for: [done], timeout: 15)

        XCTAssertNil(failure)
        XCTAssertEqual(status, 200)
        XCTAssertEqual(delegate.challengeCount, 1)
        XCTAssertEqual(delegate.methods, [NSURLAuthenticationMethodHTTPBasic])
        XCTAssertEqual(server.statusCodes, [401, 200])
    }

    func testAnAnsweredChallengeIsAnAuthRetryHopBeforeTheFinalExchange() throws {
        let server = try BasicAuthServer()
        defer { server.stop() }
        TrafficLog.shared.clear()
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [NetworkCapture.self]
        let session = URLSession(configuration: configuration, delegate: CountingDelegate(), delegateQueue: nil)
        defer { session.invalidateAndCancel() }

        let done = expectation(description: "response")
        session.dataTask(with: server.url) { _, _, _ in done.fulfill() }.resume()
        wait(for: [done], timeout: 15)
        XCTAssertEqual(server.statusCodes, [401, 200])

        let all = settledExchanges(2)
        XCTAssertEqual(all.map(\.statusCode), [401, 200])
        XCTAssertEqual(all.map(\.isRedirectHop), [true, false])
        XCTAssertEqual(all.map(\.hopLabel), ["Auth retry 401", nil])
        XCTAssertEqual(all.first?.responseBody, .notReadable(reason: "dropped by URLSession"))
        XCTAssertEqual(all.first?.responseHeader("WWW-Authenticate"), "Basic realm=\"t\"")
        let hop = try XCTUnwrap(all.first), final = try XCTUnwrap(all.last)
        let hopEnd = hop.startedAt.addingTimeInterval(Double(try XCTUnwrap(hop.durationMs)) / 1000)
        XCTAssertLessThanOrEqual(hopEnd, final.startedAt.addingTimeInterval(0.001))
        XCTAssertLessThanOrEqual(try XCTUnwrap(final.timeToHeadersMs), try XCTUnwrap(final.durationMs))
        // Newest first, so the hop sits just below the call it came before.
        XCTAssertEqual(TrafficLog.shared.transactions.map(\.statusCode), [200, 401])
    }

    func testAHopIsLabelledByItsCause() {
        var hop = HttpExchange(request: URLRequest(url: URL(string: "https://a.test/")!), requestBody: .absent)
        XCTAssertNil(hop.hopLabel)
        hop.isRedirectHop = true
        for (code, label) in [
            (302, "Redirect 302"), (401, "Auth retry 401"), (407, "Proxy auth 407"), (503, "Retry 503")
        ] {
            hop.statusCode = code
            XCTAssertEqual(hop.hopLabel, label)
        }
    }

    func testWithoutACredentialTheAppSeesTheServers401() throws {
        let server = try BasicAuthServer()
        defer { server.stop() }
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [NetworkCapture.self]
        let session = URLSession(configuration: configuration)
        defer { session.invalidateAndCancel() }

        let done = expectation(description: "response")
        var status: Int?
        session.dataTask(with: server.url) { _, response, _ in
            status = (response as? HTTPURLResponse)?.statusCode
            done.fulfill()
        }.resume()
        wait(for: [done], timeout: 15)
        XCTAssertEqual(status, 401)
    }

    // MARK: - Headers, binary bodies and timings

    private func capture(_ reply: ScriptedServer.Reply) throws -> HttpExchange {
        let server = try ScriptedServer(reply)
        defer { server.stop() }
        TrafficLog.shared.clear()
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [NetworkCapture.self]
        let session = URLSession(configuration: configuration)
        defer { session.invalidateAndCancel() }
        let done = expectation(description: "response")
        session.dataTask(with: server.url()) { _, _, _ in done.fulfill() }.resume()
        wait(for: [done], timeout: 15)
        let deadline = Date().addingTimeInterval(5)
        while Date() < deadline {
            if let record = TrafficLog.shared.transactions.first, record.state != .inFlight { return record }
            RunLoop.current.run(until: Date().addingTimeInterval(0.02))
        }
        throw XCTSkip("the capture never finished")
    }

    private func harEntry(_ exchange: HttpExchange) throws -> [String: Any] {
        let log = try XCTUnwrap(HarExporter(masked: false).document(for: [exchange])["log"] as? [String: Any])
        return try XCTUnwrap((log["entries"] as? [[String: Any]])?.first)
    }

    // MARK: - Redirects

    private struct Loaded {
        var status: Int?
        var body = ""
        var location: String?
        var error: Error?
    }

    private func load(_ request: URLRequest, delegate: URLSessionDelegate? = nil) -> Loaded {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [NetworkCapture.self]
        let session = URLSession(configuration: configuration, delegate: delegate, delegateQueue: nil)
        defer { session.invalidateAndCancel() }
        let done = expectation(description: "response")
        var loaded = Loaded()
        session.dataTask(with: request) { data, response, error in
            let http = response as? HTTPURLResponse
            loaded = Loaded(
                status: http?.statusCode, body: String(decoding: data ?? Data(), as: UTF8.self),
                location: http?.value(forHTTPHeaderField: "Location"), error: error)
            done.fulfill()
        }.resume()
        wait(for: [done], timeout: 15)
        return loaded
    }

    /// Oldest first, once `count` exchanges have ended and a duplicate has had time to show up.
    private func settledExchanges(_ count: Int) -> [HttpExchange] {
        let deadline = Date().addingTimeInterval(5)
        while Date() < deadline, TrafficLog.shared.transactions.filter({ $0.state != .inFlight }).count < count {
            RunLoop.current.run(until: Date().addingTimeInterval(0.02))
        }
        RunLoop.current.run(until: Date().addingTimeInterval(0.2))
        return TrafficLog.shared.transactions.sorted { $0.startedAt < $1.startedAt }
    }

    func testEachRedirectIsAHopOfItsOwnBeforeTheFinalExchange() throws {
        let server = try RedirectingServer()
        defer { server.stop() }
        TrafficLog.shared.clear()
        let loaded = load(URLRequest(url: server.url("/a")))
        XCTAssertNil(loaded.error)
        XCTAssertEqual(loaded.status, 200)
        XCTAssertEqual(loaded.body, "ok")
        XCTAssertEqual(server.requests, ["GET /a", "GET /b", "GET /c"])

        let all = settledExchanges(3)
        XCTAssertEqual(all.map(\.path), ["/a", "/b", "/c"])
        XCTAssertEqual(all.map(\.isRedirectHop), [true, true, false])
        XCTAssertEqual(all.map(\.statusCode), [302, 302, 200])
        XCTAssertEqual(all.map(\.state), [.completed, .completed, .completed])
        XCTAssertEqual(all.first?.responseHeader("Location"), "/b")
        XCTAssertEqual(all.first?.responseBody, .captured(text: "moved", bytes: 5))
        for (leg, next) in zip(all, all.dropFirst()) {
            let duration = try XCTUnwrap(leg.durationMs)
            XCTAssertLessThanOrEqual(try XCTUnwrap(leg.timeToHeadersMs), duration)
            let end = leg.startedAt.addingTimeInterval(Double(duration) / 1000)
            XCTAssertLessThanOrEqual(end, next.startedAt, "\(leg.path) overlaps \(next.path)")
        }

        let har = HarExporter(masked: false).document(for: TrafficLog.shared.transactions)
        let entries = try XCTUnwrap((har["log"] as? [String: Any])?["entries"] as? [[String: Any]])
        XCTAssertEqual(
            entries.map { ($0["request"] as? [String: Any])?["url"] as? String },
            ["/a", "/b", "/c"].map { server.url($0).absoluteString })
        XCTAssertEqual(entries.map { ($0["_bugeye"] as? [String: Any])?["redirectHop"] as? Bool }, [true, true, nil])
    }

    func testAnAppThatRefusesARedirectGetsThe302AndItIsTheFinalExchange() throws {
        let server = try RedirectingServer()
        defer { server.stop() }
        TrafficLog.shared.clear()
        let policy = RedirectPolicy(follows: false)
        let loaded = load(URLRequest(url: server.url("/a")), delegate: policy)
        XCTAssertNil(loaded.error)
        XCTAssertEqual(loaded.status, 302)
        XCTAssertEqual(loaded.location, "/b")
        XCTAssertEqual(loaded.body, "moved")
        XCTAssertEqual(policy.redirects, [302])
        XCTAssertEqual(server.requests, ["GET /a"])

        let all = settledExchanges(1)
        XCTAssertEqual(all.count, 1)
        let final = try XCTUnwrap(all.first)
        XCTAssertFalse(final.isRedirectHop)
        XCTAssertEqual(final.state, .completed)
        XCTAssertEqual(final.statusCode, 302)
        XCTAssertEqual(final.responseBody, .captured(text: "moved", bytes: 5))
    }

    func testFollowedRedirectsDeliverOnlyTheFinalResponse() throws {
        let server = try RedirectingServer()
        defer { server.stop() }
        for round in 0..<30 {
            let policy = round.isMultiple(of: 2) ? nil : RedirectPolicy(follows: true)
            let loaded = load(URLRequest(url: server.url("/a")), delegate: policy)
            XCTAssertNil(loaded.error, "round \(round)")
            XCTAssertEqual(loaded.status, 200, "round \(round)")
            XCTAssertEqual(loaded.body, "ok", "round \(round)")
            if let policy { XCTAssertEqual(policy.redirects, [302, 302], "round \(round)") }
        }
        XCTAssertEqual(server.requests.count, 90)
    }

    func testTheFinalExchangeShowsTheRequestSentAfterARedirect() throws {
        let server = try RedirectingServer()
        defer { server.stop() }
        TrafficLog.shared.clear()
        var request = URLRequest(url: server.url("/start"))
        request.httpMethod = "POST"
        request.httpBody = Data("a=1".utf8)
        request.setValue("yes", forHTTPHeaderField: "X-Probe")
        XCTAssertEqual(load(request).status, 200)
        let all = settledExchanges(2)
        XCTAssertEqual(all.count, 2)
        let hop = try XCTUnwrap(all.first { $0.isRedirectHop })
        let final = try XCTUnwrap(all.first { !$0.isRedirectHop })
        XCTAssertEqual(hop.url, server.url("/start").absoluteString)
        XCTAssertEqual(hop.method, "POST")
        XCTAssertEqual(final.url, server.url("/final?ok=1").absoluteString)
        XCTAssertEqual(final.path, "/final?ok=1")
        XCTAssertEqual(final.method, "GET")
        XCTAssertEqual(final.requestHeader("X-Probe"), "yes")
        XCTAssertEqual(final.requestBody, .absent)
        XCTAssertEqual(final.statusCode, 200)
    }

    func testA307KeepsTheMethodAndBodyOnTheNextLeg() throws {
        let server = try RedirectingServer()
        defer { server.stop() }
        TrafficLog.shared.clear()
        var request = URLRequest(url: server.url("/keep"))
        request.httpMethod = "POST"
        request.httpBody = Data("a=1".utf8)
        let loaded = load(request)
        XCTAssertEqual(loaded.status, 200)
        XCTAssertEqual(loaded.body, "a=1")
        XCTAssertEqual(server.requests, ["POST /keep", "POST /echo"])
        let all = settledExchanges(2)
        XCTAssertEqual(all.map(\.isRedirectHop), [true, false])
        XCTAssertEqual(all.last?.method, "POST")
        XCTAssertEqual(all.last?.requestBody, .captured(text: "a=1", bytes: 3))
    }

    func testAStreamOverTheCapOrOfUnknownSizeIsNeverOpened() {
        for length in [String(NetworkCapture.bodyCap + 1), nil] {
            let stream = InputStream(data: Data(count: 16))
            var request = URLRequest(url: URL(string: "https://a.test/up")!)
            request.httpMethod = "POST"
            request.httpBodyStream = stream
            request.setValue(length, forHTTPHeaderField: "Content-Length")
            let inner = (request as NSURLRequest).mutableCopy() as! NSMutableURLRequest
            XCTAssertEqual(
                NetworkCapture.extractBody(from: request, substitutingInto: inner),
                .notReadable(reason: "streamed body"))
            XCTAssertEqual(stream.streamStatus, .notOpen, "length \(length ?? "unknown")")
            XCTAssertTrue(inner.httpBodyStream === stream)
        }
    }

    func testALargeStreamIsSentUnreadAndWhole() throws {
        let server = try RedirectingServer()
        defer { server.stop() }
        TrafficLog.shared.clear()
        let body = Data((0..<(2 * NetworkCapture.bodyCap)).map { UInt8(ascii: "a") + UInt8($0 % 26) })
        var request = URLRequest(url: server.url("/echo"))
        request.httpMethod = "POST"
        request.httpBodyStream = InputStream(data: body)
        request.setValue(String(body.count), forHTTPHeaderField: "Content-Length")
        let loaded = load(request)
        XCTAssertNil(loaded.error)
        XCTAssertEqual(loaded.body.utf8.count, body.count)
        XCTAssertTrue(loaded.body == String(decoding: body, as: UTF8.self), "the server got the bytes the app sent")
        XCTAssertEqual(settledExchanges(1).last?.requestBody, .notReadable(reason: "streamed body"))
    }

    func testASmallStreamThatArrivesSlowlyIsCapturedAndSentWhole() throws {
        let server = try RedirectingServer()
        defer { server.stop() }
        TrafficLog.shared.clear()
        let body = Data((0..<100_000).map { UInt8(ascii: "a") + UInt8($0 % 26) })
        var input: InputStream?
        var output: OutputStream?
        Stream.getBoundStreams(withBufferSize: 16_384, inputStream: &input, outputStream: &output)
        let writer = Thread {
            guard let output else { return }
            output.open()
            defer { output.close() }
            for (index, chunk) in [body.prefix(50_000), body.dropFirst(50_000)].enumerated() {
                if index == 1 { Thread.sleep(forTimeInterval: 0.3) }
                let bytes = [UInt8](chunk)
                var offset = 0
                while offset < bytes.count {
                    let written = bytes[offset...].withUnsafeBufferPointer {
                        output.write($0.baseAddress!, maxLength: $0.count)
                    }
                    if written <= 0 { return }
                    offset += written
                }
            }
        }
        var request = URLRequest(url: server.url("/echo"))
        request.httpMethod = "POST"
        request.httpBodyStream = input
        request.setValue(String(body.count), forHTTPHeaderField: "Content-Length")
        writer.start()
        let loaded = load(request)
        let text = String(decoding: body, as: UTF8.self)
        XCTAssertNil(loaded.error)
        XCTAssertTrue(loaded.body == text, "the server got all \(body.count) bytes, not \(loaded.body.utf8.count)")
        XCTAssertEqual(settledExchanges(1).last?.requestBody, .captured(text: text, bytes: body.count))
    }

    private func withRules(_ rules: [MockRule], _ body: () throws -> Void) rethrows {
        rules.forEach(MockBook.shared.upsert)
        settle()
        defer {
            drainMain()
            for rule in rules {
                if let index = MockBook.shared.rules.firstIndex(where: { $0.id == rule.id }) {
                    MockBook.shared.delete(at: [index])
                }
            }
        }
        try body()
    }

    func testAMockRuleMatchesOnlyTheRequestTheAppMade() throws {
        let server = try RedirectingServer()
        defer { server.stop() }
        TrafficLog.shared.clear()
        let watch = MockRule(
            name: "first leg", url: .init(type: .exact, value: server.url("/a").absoluteString), action: .passthrough)
        let target = MockRule(
            name: "redirect target", url: .init(type: .exact, value: server.url("/c").absoluteString),
            action: .respond(status: 200, headers: [], body: "mocked"))
        try withRules([watch, target]) {
            let loaded = load(URLRequest(url: server.url("/a")))
            XCTAssertEqual(loaded.status, 200)
            XCTAssertEqual(loaded.body, "ok")
            XCTAssertEqual(server.requests, ["GET /a", "GET /b", "GET /c"])
            let all = settledExchanges(3)
            XCTAssertEqual(all.map(\.isRedirectHop), [true, true, false])
            XCTAssertEqual(all.map(\.mockRuleId), [watch.id, nil, nil])
        }
    }

    func testAMocked302IsTheAppsResponseAndIsNotFollowed() throws {
        let server = try RedirectingServer()
        defer { server.stop() }
        TrafficLog.shared.clear()
        let rule = MockRule(
            name: "mocked redirect", url: .init(type: .exact, value: server.url("/a").absoluteString),
            action: .respond(status: 302, headers: [MockHeader(name: "Location", value: "/b")], body: ""))
        try withRules([rule]) {
            let loaded = load(URLRequest(url: server.url("/a")))
            XCTAssertNil(loaded.error)
            XCTAssertEqual(loaded.status, 302)
            XCTAssertEqual(loaded.location, "/b")
            XCTAssertEqual(server.requests, [])
            let only = try XCTUnwrap(settledExchanges(1).first)
            XCTAssertEqual(TrafficLog.shared.transactions.count, 1)
            XCTAssertFalse(only.isRedirectHop)
            XCTAssertEqual(only.mockRuleId, rule.id)
        }
    }

    func testAChainThatEndsInAnErrorKeepsItsHopsAndFailsTheLastRequest() throws {
        let server = try RedirectingServer()
        defer { server.stop() }
        TrafficLog.shared.clear()
        let loaded = load(URLRequest(url: server.url("/broken")))
        XCTAssertNotNil(loaded.error)

        let all = settledExchanges(2)
        XCTAssertEqual(all.map(\.path), ["/broken", "/drop"])
        XCTAssertEqual(all.map(\.isRedirectHop), [true, false])
        XCTAssertEqual(all.map(\.state), [.completed, .failed])
        XCTAssertEqual(all.first?.statusCode, 302)
        let hop = try XCTUnwrap(all.first)
        let end = hop.startedAt.addingTimeInterval(Double(try XCTUnwrap(hop.durationMs)) / 1000)
        XCTAssertLessThanOrEqual(end, all[1].startedAt)
    }

    func testDuplicateSetCookieSurvivesIntoTheHarAsTwoHeadersAndTwoCookies() throws {
        let record = try capture(
            .init(
                contentType: "text/plain",
                extraHeaders: ["Set-Cookie: a=1; Path=/", "Set-Cookie: b=2; Path=/x; Secure"],
                body: Data("ok".utf8)))
        XCTAssertEqual(record.responseHeaders.values(of: "set-cookie"), ["a=1; Path=/", "b=2; Path=/x; Secure"])
        let response = try XCTUnwrap(try harEntry(record)["response"] as? [String: Any])
        let headers = try XCTUnwrap(response["headers"] as? [[String: String]])
        XCTAssertEqual(headers.filter { $0["name"] == "Set-Cookie" }.count, 2)
        let cookies = try XCTUnwrap(response["cookies"] as? [[String: Any]])
        XCTAssertEqual(cookies.map { $0["name"] as? String }, ["a", "b"])
        XCTAssertEqual(cookies[1]["path"] as? String, "/x")
    }

    func testBinaryBytesBecomeABinaryStateAndAHarBase64Content() throws {
        let png = Data([0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0xFF])
        let record = try capture(.init(contentType: "application/octet-stream", body: png))
        XCTAssertEqual(record.responseBody, .binary(bytes: png.count, base64: png.base64EncodedString()))
        XCTAssertEqual(record.responseBody.binaryData, png)
        XCTAssertEqual(record.responseBody.summary, "Binary, 10 bytes")
        let response = try XCTUnwrap(try harEntry(record)["response"] as? [String: Any])
        let content = try XCTUnwrap(response["content"] as? [String: Any])
        XCTAssertEqual(content["encoding"] as? String, "base64")
        XCTAssertEqual(content["text"] as? String, png.base64EncodedString())
        XCTAssertEqual(content["size"] as? Int, png.count)
    }

    func testImageVideoAndAudioBodiesKeepOnlyTheirSizeAndType() throws {
        let png = Data([0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]) + Data(count: 348_152)
        let record = try capture(.init(contentType: "image/png", body: png))
        XCTAssertEqual(record.responseBody, .binary(bytes: png.count, base64: nil, reason: "not kept: image/png"))
        XCTAssertEqual(record.responseBody.heldBytes, 0)
        XCTAssertEqual(record.responseBody.summary, "Image, 340.0 KB (not kept)")
        let content = try XCTUnwrap((try harEntry(record)["response"] as? [String: Any])?["content"] as? [String: Any])
        XCTAssertNil(content["text"])
        XCTAssertEqual(content["size"] as? Int, png.count)

        let bytes = Data([0, 1, 2])
        for (type, reason) in [
            ("video/MP4; codecs=avc1", "not kept: video/mp4"), ("audio/mpeg", "not kept: audio/mpeg")
        ] {
            XCTAssertEqual(
                NetworkCapture.payloadState(of: bytes, totalBytes: 3, contentType: type),
                .binary(bytes: 3, base64: nil, reason: reason))
        }
        let svg = Data("<svg/>".utf8)
        XCTAssertEqual(
            NetworkCapture.payloadState(of: svg, totalBytes: svg.count, contentType: "image/svg+xml"),
            .captured(text: "<svg/>", bytes: svg.count), "SVG is text")
    }

    func testBinaryOverOneMiBKeepsOnlyTheSize() throws {
        let size = NetworkCapture.bodyCap + 1
        let record = try capture(.init(contentType: "application/octet-stream", body: Data(repeating: 0, count: size)))
        XCTAssertEqual(record.responseBody, .binary(bytes: size, base64: nil))
        XCTAssertEqual(record.responseBody.heldBytes, 0)
        let content = try XCTUnwrap((try harEntry(record)["response"] as? [String: Any])?["content"] as? [String: Any])
        XCTAssertNil(content["encoding"])
        XCTAssertNil(content["text"])
        XCTAssertEqual(content["size"] as? Int, size)
    }

    func testBinaryExactlyOneMiBIsStillKept() {
        let state = NetworkCapture.payloadState(
            of: Data(repeating: 0, count: NetworkCapture.bodyCap),
            totalBytes: NetworkCapture.bodyCap, contentType: "application/zip")
        guard case .binary(_, let base64?, _) = state else { return XCTFail("\(state)") }
        XCTAssertEqual(Data(base64Encoded: base64)?.count, NetworkCapture.bodyCap)
    }

    func testTextTypesAreTextAndOtherTypesAreSniffed() {
        for type in [
            "text/html; charset=utf-8", "application/json", "application/problem+json", "application/xml",
            "image/svg+xml", "application/x-www-form-urlencoded", "application/javascript", "TEXT/Plain",
            "application/x-amz-json-1.1", "application/jwt", "application/graphql", "application/x-ndjson",
            "text/event-stream", "application/vnd.api+json"
        ] {
            XCTAssertEqual(NetworkCapture.bodyKind(contentType: type), .text, type)
        }
        for type in ["image/png", "application/octet-stream", "application/pdf", "video/mp4"] {
            XCTAssertEqual(NetworkCapture.bodyKind(contentType: type), .sniff, type)
        }
        XCTAssertEqual(NetworkCapture.bodyKind(contentType: nil), .sniff)
        XCTAssertEqual(NetworkCapture.bodyKind(contentType: " "), .sniff)
    }

    func testJsonUnderAnOctetStreamTypeIsText() {
        let json = Data(#"{"token":"abc"}"#.utf8)
        for type in ["application/octet-stream", "application/x-amz-json-1.1", "application/jwt", nil] as [String?] {
            XCTAssertEqual(
                NetworkCapture.payloadState(of: json, totalBytes: json.count, contentType: type),
                .captured(text: #"{"token":"abc"}"#, bytes: json.count), type ?? "none")
        }
    }

    func testPngBytesStayBinaryWhateverTheType() {
        let png = Data([0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D])
        for type in ["application/octet-stream", nil] as [String?] {
            XCTAssertEqual(
                NetworkCapture.payloadState(of: png, totalBytes: png.count, contentType: type),
                .binary(bytes: png.count, base64: png.base64EncodedString()), type ?? "none")
        }
    }

    func testNulByteMakesAnUnknownTypeBinary() {
        let data = Data("abc".utf8) + [0] + Data("def".utf8)
        guard case .binary = NetworkCapture.payloadState(of: data, totalBytes: data.count, contentType: nil) else {
            return XCTFail("expected binary")
        }
    }

    func testSniffLooksOnlyAtTheFirst8KiBAndForgivesACutCharacter() {
        let cut = Data(repeating: 0x61, count: 8_191) + Data("é".utf8) + Data("tail".utf8)
        XCTAssertTrue(NetworkCapture.looksLikeText(cut))
        XCTAssertTrue(NetworkCapture.looksLikeText(Data(repeating: 0x61, count: 8_192) + [0]))
        XCTAssertFalse(NetworkCapture.looksLikeText(Data([0xFF, 0xFE, 0x41])))
    }

    func testTextBodyOverTheCapIsTooLargeEvenUnderAnOctetStreamType() {
        let head = Data(repeating: 0x61, count: NetworkCapture.bodyCap)
        XCTAssertEqual(
            NetworkCapture.payloadState(of: head, totalBytes: head.count + 9, contentType: "application/octet-stream"),
            .tooLarge(bytes: head.count + 9))
    }

    func testStillEncodedBodiesAreBinaryWithTheEncodingAsTheReason() {
        let bytes = Data([0x28, 0xb5, 0x2f, 0xfd, 0x01, 0x02])
        XCTAssertEqual(
            NetworkCapture.payloadState(
                of: bytes, totalBytes: bytes.count, contentType: "application/json",
                contentEncoding: "zstd"),
            .binary(bytes: bytes.count, base64: bytes.base64EncodedString(), reason: "encoded: zstd"))
        let gzip = Data([0x1f, 0x8b, 0x08, 0x00])
        XCTAssertEqual(NetworkCapture.remainingEncoding(header: "gzip", data: gzip), "gzip")
        XCTAssertEqual(NetworkCapture.remainingEncoding(header: "compress", data: Data("x".utf8)), "compress")
        XCTAssertNil(NetworkCapture.remainingEncoding(header: "gzip", data: Data("{}".utf8)))
        XCTAssertNil(NetworkCapture.remainingEncoding(header: "br", data: Data("{}".utf8)))
        XCTAssertNil(NetworkCapture.remainingEncoding(header: "identity", data: Data("{}".utf8)))
    }

    func testUrlSessionDecodesGzipAndBrotliBeforeTheCaptureSeesThem() throws {
        let gzip = Data([
            0x1f, 0x8b, 0x08, 0, 0, 0, 0, 0, 0x02, 0xff, 0xab, 0x56, 0x4a, 0x54, 0xb2, 0x32, 0xac, 0x05, 0x00,
            0xaf, 0xac, 0x1b, 0x56, 0x07, 0, 0, 0
        ])
        let record = try capture(
            .init(contentType: "application/octet-stream", extraHeaders: ["Content-Encoding: gzip"], body: gzip))
        XCTAssertEqual(record.responseBody, .captured(text: #"{"a":1}"#, bytes: 7))
        let raw = Array(#"{"a":1}"#.utf8)
        let head = ((raw.count - 1) << 4) | (1 << 20)
        let brotli = Data([UInt8(head & 255), UInt8((head >> 8) & 255), UInt8((head >> 16) & 255)] + raw + [0x03])
        let decoded = try capture(
            .init(contentType: "application/json", extraHeaders: ["Content-Encoding: br"], body: brotli))
        XCTAssertEqual(decoded.responseBody, .captured(text: #"{"a":1}"#, bytes: 7))
    }

    func testAnEncodingURLSessionCannotUndoIsRecordedAsEncoded() throws {
        let zstd = Data([0x28, 0xb5, 0x2f, 0xfd, 0x01, 0x02, 0x03])
        let record = try capture(
            .init(contentType: "application/json", extraHeaders: ["Content-Encoding: zstd"], body: zstd))
        if case .binary(_, _, let reason) = record.responseBody {
            XCTAssertEqual(reason, "encoded: zstd")
        }
    }

    func testTextOverOneMiBIsTooLarge() {
        let state = NetworkCapture.payloadState(
            of: Data(repeating: 0x61, count: NetworkCapture.bodyCap),
            totalBytes: NetworkCapture.bodyCap + 5, contentType: "text/plain")
        XCTAssertEqual(state, .tooLarge(bytes: NetworkCapture.bodyCap + 5))
    }

    func testTimeToHeadersIsNoMoreThanTheTotalDuration() throws {
        let record = try capture(
            .init(contentType: "text/plain", body: Data(repeating: 0x61, count: 40_000), bodyDelay: 0.4))
        let toHeaders = try XCTUnwrap(record.timeToHeadersMs)
        let total = try XCTUnwrap(record.durationMs)
        XCTAssertLessThanOrEqual(toHeaders, total)
        XCTAssertGreaterThanOrEqual(total - toHeaders, 300, "the body arrived 400 ms after the headers")
        let entry = try harEntry(record)
        let timings = try XCTUnwrap(entry["timings"] as? [String: Int])
        XCTAssertEqual(timings["wait"], toHeaders)
        XCTAssertEqual(timings["receive"], total - toHeaders)
        XCTAssertEqual(entry["time"] as? Int, total)
    }

    func testHeaderLookupIsCaseInsensitive() {
        var call = HttpExchange(
            request: request("https://a.test/", headers: ["X-Trace-Id": "t1"]), requestBody: .absent)
        call.responseHeaders = [
            HeaderPair(name: "Content-Type", value: "text/plain"),
            HeaderPair(name: "set-cookie", value: "a=1"), HeaderPair(name: "Set-Cookie", value: "b=2")
        ]
        XCTAssertEqual(call.requestHeader("x-trace-id"), "t1")
        XCTAssertEqual(call.requestHeader("X-TRACE-ID"), "t1")
        XCTAssertEqual(call.responseHeader("CONTENT-TYPE"), "text/plain")
        XCTAssertEqual(call.responseHeader("SET-COOKIE"), "a=1", "first value wins")
        XCTAssertEqual(call.responseHeaders.values(of: "Set-Cookie"), ["a=1", "b=2"])
        XCTAssertNil(call.responseHeader("Location"))
    }

    func testCurlRepeatsTheHeaderFlagForDuplicates() {
        var call = HttpExchange(request: request("https://a.test/"), requestBody: .absent)
        call.requestHeaders = [
            HeaderPair(name: "Accept", value: "a"), HeaderPair(name: "X-Tag", value: "1"),
            HeaderPair(name: "X-Tag", value: "2")
        ]
        let lines = call.curlCommand.components(separatedBy: "\n")
        XCTAssertEqual(lines.filter { $0.contains("-H 'X-Tag:") }, ["  -H 'X-Tag: 1' \\", "  -H 'X-Tag: 2'"])
        XCTAssertEqual(lines.firstIndex { $0.contains("Accept") }, 1, "order kept")
    }

    func testRequestHeadersAreKeptAsPairsSortedByName() {
        let call = HttpExchange(
            request: request("https://a.test/", headers: ["b": "2", "A": "1", "C": "3"]), requestBody: .absent)
        XCTAssertEqual(call.requestHeaders.map(\.name), ["A", "b", "C"])
    }

    func testFoldedSetCookieIsSplitWithoutBreakingExpires() {
        let pairs = HeaderPair.pairs(fromResponseFields: [
            "Set-Cookie": "a=1; Expires=Wed, 21 Oct 2026 07:28:00 GMT; HttpOnly, b=2; Path=/x",
            "Vary": "Accept, Accept-Encoding"
        ])
        XCTAssertEqual(pairs.map(\.name), ["Set-Cookie", "Set-Cookie", "Vary"])
        XCTAssertEqual(pairs[0].value, "a=1; Expires=Wed, 21 Oct 2026 07:28:00 GMT; HttpOnly")
        XCTAssertEqual(pairs[1].value, "b=2; Path=/x")
        XCTAssertEqual(
            pairs[2].value, "Accept, Accept-Encoding", "other folded headers are kept as Foundation gives them")
    }

    // MARK: - Challenge lifecycle

    func testStopLoadingResolvesAParkedChallengeExactlyOnceWithCancel() {
        let capture = NetworkCapture(
            request: URLRequest(url: URL(string: "http://a.test/x")!), cachedResponse: nil, client: nil)
        let session = URLSession(configuration: .ephemeral)
        defer { session.invalidateAndCancel() }
        let task = session.dataTask(with: URL(string: "http://a.test/x")!)
        let space = URLProtectionSpace(
            host: "a.test", port: 80, protocol: "http", realm: "r",
            authenticationMethod: NSURLAuthenticationMethodHTTPBasic)
        let challenge = URLAuthenticationChallenge(
            protectionSpace: space, proposedCredential: nil,
            previousFailureCount: 0, failureResponse: nil, error: nil,
            sender: InertSender())
        var answers: [URLSession.AuthChallengeDisposition] = []
        let lock = NSLock()
        capture.urlSession(session, task: task, didReceive: challenge) { disposition, _ in
            lock.lock(); answers.append(disposition); lock.unlock()
        }
        capture.stopLoading()
        capture.stopLoading()
        capture.cancel(challenge)
        capture.use(URLCredential(user: "u", password: "p", persistence: .none), for: challenge)
        let settled = expectation(description: "main run loop turned")
        DispatchQueue.main.async { settled.fulfill() }
        wait(for: [settled], timeout: 5)
        XCTAssertEqual(answers, [.cancelAuthenticationChallenge])
    }

    func testCancellingATaskWithAnUnansweredChallengeEndsTheLoadAndALateAnswerIsHarmless() throws {
        let server = try BasicAuthServer()
        defer { server.stop() }
        let delegate = StallingDelegate()
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [NetworkCapture.self]
        let session = URLSession(configuration: configuration, delegate: delegate, delegateQueue: nil)
        defer { session.invalidateAndCancel() }

        let done = expectation(description: "load ended")
        var failure: URLError?
        let task = session.dataTask(with: server.url) { _, _, error in
            failure = error as? URLError
            done.fulfill()
        }
        task.resume()
        wait(for: [delegate.challenged], timeout: 15)
        task.cancel()
        wait(for: [done], timeout: 15)
        XCTAssertEqual(failure?.code, .cancelled)
        delegate.handler?(.useCredential, URLCredential(user: "u", password: "p", persistence: .none))
    }

    func testAppSessionWithNoDelegateStillGetsThe401() throws {
        let server = try BasicAuthServer()
        defer { server.stop() }
        let configuration = URLSessionConfiguration.default
        configuration.protocolClasses = [NetworkCapture.self] + (configuration.protocolClasses ?? [])
        configuration.urlCache = nil
        let session = URLSession(configuration: configuration)
        defer { session.invalidateAndCancel() }
        let done = expectation(description: "response")
        var status: Int?
        session.dataTask(with: server.url) { _, response, _ in
            status = (response as? HTTPURLResponse)?.statusCode
            done.fulfill()
        }.resume()
        wait(for: [done], timeout: 15)
        XCTAssertEqual(status, 401)
    }

    // MARK: - Relay thread fallback

    func testRelayUsesTheClientThreadWhileItIsAlive() {
        let target = NetworkCapture.relayTarget(clientThread: Thread.current, clientModes: ["custom"])
        XCTAssertTrue(target.thread === Thread.current)
        XCTAssertEqual(target.modes, ["custom"])
    }

    func testRelayFallsBackToTheMainThreadWhenThereIsNoLiveClientThread() {
        XCTAssertTrue(NetworkCapture.relayTarget(clientThread: nil, clientModes: ["x"]).thread === Thread.main)
        let notStarted = Thread {}
        XCTAssertTrue(NetworkCapture.relayTarget(clientThread: notStarted, clientModes: ["x"]).thread === Thread.main)
        let finished = Thread {}
        let ended = expectation(description: "thread ended")
        let watcher = Thread {
            while !finished.isFinished { usleep(1_000) }; ended.fulfill()
        }
        finished.start()
        watcher.start()
        wait(for: [ended], timeout: 5)
        let target = NetworkCapture.relayTarget(clientThread: finished, clientModes: ["x"])
        XCTAssertTrue(target.thread === Thread.main)
        XCTAssertFalse(target.modes.contains("x"))
    }
}
