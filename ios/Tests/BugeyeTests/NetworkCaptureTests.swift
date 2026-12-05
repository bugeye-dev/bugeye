import XCTest
import Network
@testable import Bugeye

/// A one-purpose HTTP/1.1 server on 127.0.0.1: answers 401 + `WWW-Authenticate: Basic` until the
/// request carries an `Authorization: Basic` header, then 200. Closes every connection.
private final class BasicAuthServer {
    private let listener: NWListener
    private let queue = DispatchQueue(label: "bugeye.tests.server")
    private let lock = NSLock()
    private var served: [Int] = []

    /// Status codes sent so far, in order.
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
            let reply = authorized
                ? "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok"
                : "HTTP/1.1 401 Unauthorized\r\nWWW-Authenticate: Basic realm=\"t\"\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
            connection.send(content: Data(reply.utf8), completion: .contentProcessed { _ in connection.cancel() })
        }
    }
}

/// Plays the app's own `URLSessionDelegate`: counts challenges and answers them.
private final class CountingDelegate: NSObject, URLSessionTaskDelegate {
    private let lock = NSLock()
    private var count = 0
    var challengeCount: Int { lock.lock(); defer { lock.unlock() }; return count }
    var methods: [String] = []

    func urlSession(_ session: URLSession,
                    task: URLSessionTask,
                    didReceive challenge: URLAuthenticationChallenge,
                    completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void) {
        lock.lock(); count += 1; methods.append(challenge.protectionSpace.authenticationMethod); lock.unlock()
        completionHandler(.useCredential, URLCredential(user: "user", password: "pass", persistence: .none))
    }
}

/// Never answers: keeps the completion handler so a test can answer late, or never.
private final class StallingDelegate: NSObject, URLSessionTaskDelegate {
    private let lock = NSLock()
    private(set) var handler: ((URLSession.AuthChallengeDisposition, URLCredential?) -> Void)?
    let challenged = XCTestExpectation(description: "challenged")

    func urlSession(_ session: URLSession,
                    task: URLSessionTask,
                    didReceive challenge: URLAuthenticationChallenge,
                    completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void) {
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

    func testWithoutACredentialTheAppSeesTheServers401() throws {
        let server = try BasicAuthServer()
        defer { server.stop() }
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [NetworkCapture.self]
        // No delegate: default handling, exactly as without Bugeye.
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

    // MARK: - Challenge lifecycle

    func testStopLoadingResolvesAParkedChallengeExactlyOnceWithCancel() {
        let capture = NetworkCapture(request: URLRequest(url: URL(string: "http://a.test/x")!), cachedResponse: nil, client: nil)
        let session = URLSession(configuration: .ephemeral)
        defer { session.invalidateAndCancel() }
        let task = session.dataTask(with: URL(string: "http://a.test/x")!)
        let space = URLProtectionSpace(host: "a.test", port: 80, protocol: "http", realm: "r",
                                       authenticationMethod: NSURLAuthenticationMethodHTTPBasic)
        let challenge = URLAuthenticationChallenge(protectionSpace: space, proposedCredential: nil,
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
        // The relay hop queued before the stop must now be a no-op.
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
        // The shape of `URLSession.shared`: no delegate, plain configuration, Bugeye in the chain.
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
        let watcher = Thread { while !finished.isFinished { usleep(1_000) }; ended.fulfill() }
        finished.start()
        watcher.start()
        wait(for: [ended], timeout: 5)
        let target = NetworkCapture.relayTarget(clientThread: finished, clientModes: ["x"])
        XCTAssertTrue(target.thread === Thread.main)
        XCTAssertFalse(target.modes.contains("x"))
    }
}
