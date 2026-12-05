import XCTest
import Network
import WebKit
@testable import Bugeye

private final class RedirectServer {
    private let listener: NWListener
    private let queue = DispatchQueue(label: "bugeye.tests.redirect")

    func url(_ path: String) -> URL { URL(string: "http://127.0.0.1:\(listener.port!.rawValue)\(path)")! }

    init() throws {
        listener = try NWListener(using: .tcp, on: .any)
        listener.newConnectionHandler = { [weak self] in self?.serve($0) }
        let ready = DispatchSemaphore(value: 0)
        listener.stateUpdateHandler = { if case .ready = $0 { ready.signal() } }
        listener.start(queue: queue)
        guard ready.wait(timeout: .now() + 5) == .success else { throw URLError(.cannotConnectToHost) }
    }

    func stop() { listener.cancel() }

    private func serve(_ connection: NWConnection) {
        connection.start(queue: queue)
        connection.receive(minimumIncompleteLength: 1, maximumLength: 16_384) { data, _, _, _ in
            let head = String(decoding: data ?? Data(), as: UTF8.self)
            let reply = head.hasPrefix("GET /old")
                ? "HTTP/1.1 302 Found\r\nLocation: /new\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                : "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: 13\r\nConnection: close\r\n\r\n<html></html>"
            connection.send(content: Data(reply.utf8), completion: .contentProcessed { _ in connection.cancel() })
        }
    }
}

private class FinishingDelegate: NSObject, WKNavigationDelegate {
    let finished = XCTestExpectation(description: "finished")
    private(set) var calls: [String] = []

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        calls.append("didFinish")
        finished.fulfill()
    }
    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        XCTFail("navigation failed: \(error)")
        finished.fulfill()
    }
    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        XCTFail("provisional navigation failed: \(error)")
        finished.fulfill()
    }
}

private final class BlockingDelegate: FinishingDelegate {
    let blockedSeen = XCTestExpectation(description: "policy asked for the blocked url")

    func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction,
                 decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        if navigationAction.request.url?.path == "/blocked" {
            decisionHandler(.cancel)
            blockedSeen.fulfill()
        } else {
            decisionHandler(.allow)
        }
    }
}

private final class AuthDelegate: FinishingDelegate {
    let challenged = XCTestExpectation(description: "challenge reached the host")

    func webView(_ webView: WKWebView, didReceive challenge: URLAuthenticationChallenge,
                 completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void) {
        challenged.fulfill()
        completionHandler(.performDefaultHandling, nil)
    }
}

private final class ChallengeSender: NSObject, URLAuthenticationChallengeSender {
    func use(_ credential: URLCredential, for challenge: URLAuthenticationChallenge) {}
    func continueWithoutCredential(for challenge: URLAuthenticationChallenge) {}
    func cancel(_ challenge: URLAuthenticationChallenge) {}
}

final class WebViewTrackingTests: XCTestCase {

    private var fileURL: URL!
    private var store: WebTrail!
    private let authChallenge = Selector(("webView:didReceiveAuthenticationChallenge:completionHandler:"))

    override func setUp() {
        super.setUp()
        fileURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("bugeye-tracking-\(UUID().uuidString).json")
        store = WebTrail(fileURL: fileURL)
        settle()
    }

    override func tearDown() {
        try? FileManager.default.removeItem(at: fileURL)
        super.tearDown()
    }

    private func makeWebView() -> WKWebView {
        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = .nonPersistent()
        return WKWebView(frame: .zero, configuration: configuration)
    }

    private func phases() -> [NavigationPhase] { store.sessions.first?.navigations.map(\.phase) ?? [] }

    func testPhasesAreRecordedForARedirectedLoad() throws {
        let server = try RedirectServer()
        defer { server.stop() }
        let host = FinishingDelegate()
        let webView = makeWebView()
        _ = store.startSession(requestedURL: server.url("/old"), authToken: nil)
        WebViewTracker.track(webView, navigationDelegate: host, store: store)

        webView.load(URLRequest(url: server.url("/old")))
        wait(for: [host.finished], timeout: 60)

        XCTAssertEqual(phases(), [.started, .redirected, .committed, .finished])
        XCTAssertEqual(host.calls, ["didFinish"], "the host still hears didFinish")
        XCTAssertEqual(store.sessions.first?.navigations.last?.url, server.url("/new").absoluteString)
    }

    func testAHostCancelIsHonouredAndRecordedAsBlocked() throws {
        let server = try RedirectServer()
        defer { server.stop() }
        let host = BlockingDelegate()
        let webView = makeWebView()
        _ = store.startSession(requestedURL: server.url("/new"), authToken: nil)
        WebViewTracker.track(webView, navigationDelegate: host, store: store)

        webView.load(URLRequest(url: server.url("/blocked")))
        wait(for: [host.blockedSeen], timeout: 60)
        drainMain()
        XCTAssertEqual(phases(), [.blocked])
        XCTAssertEqual(store.sessions.first?.navigations.first?.url, server.url("/blocked").absoluteString)

        webView.load(URLRequest(url: server.url("/new")))
        wait(for: [host.finished], timeout: 60)
        XCTAssertEqual(phases(), [.blocked, .started, .committed, .finished], "a later load is not held back")
    }

    func testWithoutAHostEveryNavigationIsAllowed() throws {
        let server = try RedirectServer()
        defer { server.stop() }
        let webView = makeWebView()
        _ = store.startSession(requestedURL: server.url("/new"), authToken: nil)
        WebViewTracker.track(webView, navigationDelegate: nil, store: store)

        webView.load(URLRequest(url: server.url("/new")))
        let finished = expectation(for: NSPredicate { _, _ in self.phases().contains(.finished) }, evaluatedWith: nil)
        wait(for: [finished], timeout: 60)
        XCTAssertEqual(phases(), [.started, .committed, .finished])
    }

    func testAMethodTheProxyDoesNotImplementStillReachesTheHost() throws {
        let host = AuthDelegate()
        let webView = makeWebView()
        WebViewTracker.track(webView, navigationDelegate: host, store: store)
        let proxy = try XCTUnwrap(webView.navigationDelegate)

        XCTAssertFalse(TrackingNavigationDelegate.instancesRespond(to: authChallenge),
                       "the proxy itself must not implement it")
        XCTAssertTrue(proxy.responds(to: authChallenge))

        let space = URLProtectionSpace(host: "a.test", port: 443, protocol: "https", realm: nil,
                                       authenticationMethod: NSURLAuthenticationMethodHTTPBasic)
        let challenge = URLAuthenticationChallenge(protectionSpace: space, proposedCredential: nil,
                                                   previousFailureCount: 0, failureResponse: nil,
                                                   error: nil, sender: ChallengeSender())
        var dispositions: [URLSession.AuthChallengeDisposition] = []
        proxy.webView?(webView, didReceive: challenge) { disposition, _ in dispositions.append(disposition) }

        wait(for: [host.challenged], timeout: 5)
        XCTAssertEqual(dispositions, [.performDefaultHandling], "the host's handler ran exactly once")
    }

    func testAMethodNoOneImplementsIsNotClaimed() throws {
        let webView = makeWebView()
        WebViewTracker.track(webView, navigationDelegate: FinishingDelegate(), store: store)
        let proxy = try XCTUnwrap(webView.navigationDelegate)
        XCTAssertFalse(proxy.responds(to: authChallenge), "WebKit must keep its own default handling")
    }

    func testTheProxyLivesAndDiesWithTheWebView() {
        weak var proxy: AnyObject?
        autoreleasepool {
            let webView = makeWebView()
            WebViewTracker.track(webView, navigationDelegate: FinishingDelegate(), store: store)
            proxy = webView.navigationDelegate
            XCTAssertNotNil(proxy, "nothing else holds the proxy, so the web view must")
        }
        let released = expectation(for: NSPredicate { _, _ in proxy == nil }, evaluatedWith: nil)
        wait(for: [released], timeout: 30)
        XCTAssertNil(proxy, "the proxy is released with the web view")
    }

    func testTheProxyHoldsTheHostWeakly() {
        let webView = makeWebView()
        weak var host: FinishingDelegate?
        autoreleasepool {
            let hostDelegate = FinishingDelegate()
            host = hostDelegate
            WebViewTracker.track(webView, navigationDelegate: hostDelegate, store: store)
        }
        XCTAssertNil(host)
        XCTAssertNotNil(webView.navigationDelegate, "the proxy stays installed")
    }
}
