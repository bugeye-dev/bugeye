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
        read(connection, Data())
    }

    // Closing with request bytes still unread resets the connection, so read the whole head first.
    private func read(_ connection: NWConnection, _ buffer: Data) {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 16_384) { [weak self] data, _, done, _ in
            guard let self else { return connection.cancel() }
            let buffer = buffer + (data ?? Data())
            guard buffer.range(of: Data("\r\n\r\n".utf8)) != nil else {
                return done || data == nil ? connection.cancel() : self.read(connection, buffer)
            }
            self.answer(String(decoding: buffer, as: UTF8.self), on: connection)
        }
    }

    private func answer(_ head: String, on connection: NWConnection) {
        let page = "<!DOCTYPE html><html><head><title>Shop</title></head><body>shop</body></html>"
        let reply =
            head.hasPrefix("GET /old")
            ? "HTTP/1.1 302 Found\r\nLocation: /new\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
            : "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: \(page.utf8.count)\r\n"
                + "Connection: close\r\n\r\n\(page)"
        connection.send(content: Data(reply.utf8), completion: .contentProcessed { _ in connection.cancel() })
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

    func webView(
        _ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction,
        decisionHandler: @escaping (WKNavigationActionPolicy) -> Void
    ) {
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

    func webView(
        _ webView: WKWebView, didReceive challenge: URLAuthenticationChallenge,
        completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void
    ) {
        challenged.fulfill()
        completionHandler(.performDefaultHandling, nil)
    }
}

private final class EveryMethodHost: NSObject, WKNavigationDelegate {
    func webView(
        _ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction,
        decisionHandler: @escaping (WKNavigationActionPolicy) -> Void
    ) { decisionHandler(.allow) }
    func webView(
        _ webView: WKWebView, decidePolicyFor navigationResponse: WKNavigationResponse,
        decisionHandler: @escaping (WKNavigationResponsePolicy) -> Void
    ) { decisionHandler(.allow) }
    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
    }
    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {}
    func webView(
        _ webView: WKWebView, didReceive challenge: URLAuthenticationChallenge,
        completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void
    ) { completionHandler(.performDefaultHandling, nil) }
    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {}
    func webView(
        _ webView: WKWebView, authenticationChallenge challenge: URLAuthenticationChallenge,
        shouldAllowDeprecatedTLS decisionHandler: @escaping (Bool) -> Void
    ) { decisionHandler(true) }
    func webView(_ webView: WKWebView, navigationAction: WKNavigationAction, didBecome download: WKDownload) {}
    func webView(_ webView: WKWebView, navigationResponse: WKNavigationResponse, didBecome download: WKDownload) {}
}

private final class ChallengeSender: NSObject, URLAuthenticationChallengeSender {
    func use(_ credential: URLCredential, for challenge: URLAuthenticationChallenge) {}
    func continueWithoutCredential(for challenge: URLAuthenticationChallenge) {}
    func cancel(_ challenge: URLAuthenticationChallenge) {}
}

@MainActor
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
        return makeVisibleWebView(configuration: configuration)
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

    func testAMethodOnlyTheHostImplementsStillReachesIt() throws {
        let host = AuthDelegate()
        let webView = makeWebView()
        WebViewTracker.track(webView, navigationDelegate: host, store: store)
        let proxy = try XCTUnwrap(webView.navigationDelegate)
        XCTAssertTrue(proxy.responds(to: authChallenge))

        let space = URLProtectionSpace(
            host: "a.test", port: 443, protocol: "https", realm: nil,
            authenticationMethod: NSURLAuthenticationMethodHTTPBasic)
        let challenge = URLAuthenticationChallenge(
            protectionSpace: space, proposedCredential: nil,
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

    func testEveryCallbackStillCompletesOnceTheHostIsGone() throws {
        let server = try RedirectServer()
        defer { server.stop() }
        let webView = makeWebView()
        weak var gone: EveryMethodHost?
        try autoreleasepool {
            let host = EveryMethodHost()
            gone = host
            WebViewTracker.track(webView, navigationDelegate: host, store: store)
            let proxy = try XCTUnwrap(webView.navigationDelegate)
            for selector in TrackingNavigationDelegate.hostOnly {
                XCTAssertTrue(TrackingNavigationDelegate.instancesRespond(to: selector), "\(selector)")
                XCTAssertEqual(proxy.responds(to: selector), host.responds(to: selector), "\(selector)")
            }
        }
        XCTAssertNil(gone)
        let proxy = try XCTUnwrap(webView.navigationDelegate as? TrackingNavigationDelegate)

        let space = URLProtectionSpace(
            host: "a.test", port: 443, protocol: "https", realm: nil,
            authenticationMethod: NSURLAuthenticationMethodServerTrust)
        let challenge = URLAuthenticationChallenge(
            protectionSpace: space, proposedCredential: nil, previousFailureCount: 0, failureResponse: nil,
            error: nil, sender: ChallengeSender())
        var answers: [String] = []
        proxy.webView(webView, didReceive: challenge) { disposition, _ in answers.append("\(disposition.rawValue)") }
        proxy.webView(webView, authenticationChallenge: challenge) { answers.append("tls \($0)") }
        proxy.webView(webView, didFailProvisionalNavigation: nil, withError: URLError(.cancelled))
        proxy.webView(webView, didFail: nil, withError: URLError(.cancelled))
        proxy.webViewWebContentProcessDidTerminate(webView)
        XCTAssertEqual(
            answers, ["\(URLSession.AuthChallengeDisposition.rejectProtectionSpace.rawValue)", "tls false"])

        // WebKit raises if a policy handler is never called or called twice.
        webView.load(URLRequest(url: server.url("/new")))
        waitForFinish(of: server.url("/new"))
    }

    func testTheProxyLivesAndDiesWithTheWebView() {
        weak var proxy: AnyObject?
        autoreleasepool {
            // Off screen, since a window would keep it alive.
            let webView = WKWebView(frame: .zero, configuration: WKWebViewConfiguration())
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

    private func track(_ webView: WKWebView) -> FinishingDelegate {
        let host = FinishingDelegate()
        WebViewTracker.track(webView, navigationDelegate: host, store: store)
        return host
    }

    private func visit(requestedPath path: String, server: RedirectServer) -> WebVisit? {
        store.sessions.first { $0.requestedURL == server.url(path).absoluteString }
    }

    func testAWebViewWithoutStartedOpensItsOwnVisit() throws {
        let server = try RedirectServer()
        defer { server.stop() }
        let webView = makeWebView()
        let host = track(webView)

        webView.load(URLRequest(url: server.url("/new")))
        wait(for: [host.finished], timeout: 60)

        XCTAssertEqual(store.sessions.count, 1)
        let visit = try XCTUnwrap(store.sessions.first)
        XCTAssertEqual(visit.requestedURL, server.url("/new").absoluteString)
        XCTAssertEqual(visit.navigations.map(\.phase), [.started, .committed, .finished])
    }

    func testAWebViewClaimsTheVisitStartedJustBefore() throws {
        let server = try RedirectServer()
        defer { server.stop() }
        let webView = makeWebView()
        let host = track(webView)
        let id = store.startSession(requestedURL: server.url("/new"), authToken: "jwt")

        webView.load(URLRequest(url: server.url("/new")))
        wait(for: [host.finished], timeout: 60)

        XCTAssertEqual(store.sessions.map(\.id), [id], "no second visit")
        XCTAssertEqual(store.sessions.first?.navigations.map(\.phase), [.started, .committed, .finished])
    }

    func testTwoWebViewsLoadingAtOnceKeepSeparateVisits() throws {
        let server = try RedirectServer()
        defer { server.stop() }
        let first = makeWebView()
        let second = makeWebView()
        let firstHost = track(first)
        let secondHost = track(second)

        first.load(URLRequest(url: server.url("/one")))
        second.load(URLRequest(url: server.url("/two")))
        wait(for: [firstHost.finished, secondHost.finished], timeout: 60)

        XCTAssertEqual(store.sessions.count, 2)
        for path in ["/one", "/two"] {
            let visit = try XCTUnwrap(visit(requestedPath: path, server: server))
            XCTAssertEqual(visit.navigations.map(\.phase), [.started, .committed, .finished])
            XCTAssertEqual(Set(visit.navigations.map(\.url)), [server.url(path).absoluteString])
        }
    }

    func testASecondWebViewDoesNotClaimAVisitTheFirstHolds() throws {
        let server = try RedirectServer()
        defer { server.stop() }
        let first = makeWebView()
        let second = makeWebView()
        let firstHost = track(first)
        let secondHost = track(second)
        let id = store.startSession(requestedURL: server.url("/one"), authToken: nil)

        first.load(URLRequest(url: server.url("/one")))
        wait(for: [firstHost.finished], timeout: 60)
        second.load(URLRequest(url: server.url("/two")))
        wait(for: [secondHost.finished], timeout: 60)

        XCTAssertEqual(store.sessions.count, 2)
        let mine = try XCTUnwrap(store.sessions.first { $0.id == id })
        XCTAssertEqual(Set(mine.navigations.map(\.url)), [server.url("/one").absoluteString])
        XCTAssertNotNil(visit(requestedPath: "/two", server: server))
    }

    func testVisitsLoadedFromDiskAreNeverClaimed() throws {
        let server = try RedirectServer()
        defer { server.stop() }
        let earlier = store.startSession(requestedURL: server.url("/old-run"), authToken: nil)
        store.flush()
        settle()

        let relaunched = WebTrail(fileURL: fileURL)
        settle()
        XCTAssertEqual(relaunched.sessions.map(\.id), [earlier])
        let webView = makeWebView()
        let host = FinishingDelegate()
        WebViewTracker.track(webView, navigationDelegate: host, store: relaunched)

        webView.load(URLRequest(url: server.url("/new")))
        wait(for: [host.finished], timeout: 60)

        XCTAssertEqual(relaunched.sessions.count, 2)
        XCTAssertEqual(relaunched.sessions.first { $0.id == earlier }?.navigations.count, 0)
        XCTAssertEqual(relaunched.sessions.first?.requestedURL, server.url("/new").absoluteString)
    }

    private func waitForFinish(of url: URL, visit id: UUID? = nil) {
        let done = expectation(
            for: NSPredicate { _, _ in
                let last =
                    (id.flatMap { id in self.store.sessions.first { $0.id == id } } ?? self.store.sessions.first)?
                    .navigations.last
                return last?.url == url.absoluteString && last?.phase == .finished
            }, evaluatedWith: nil)
        wait(for: [done], timeout: 60)
    }

    func testAReusedWebViewMovesToTheVisitStartedForItsNextURL() throws {
        let server = try RedirectServer()
        defer { server.stop() }
        let webView = makeWebView()
        _ = track(webView)
        let a = store.startSession(requestedURL: server.url("/a"), authToken: nil)
        webView.load(URLRequest(url: server.url("/a")))
        waitForFinish(of: server.url("/a"))

        let b = store.startSession(requestedURL: server.url("/b"), authToken: nil)
        webView.load(URLRequest(url: server.url("/b")))
        waitForFinish(of: server.url("/b"))

        XCTAssertEqual(store.sessions.map(\.id), [b, a])
        XCTAssertEqual(Set(store.sessions[0].navigations.map(\.url)), [server.url("/b").absoluteString])
        XCTAssertEqual(Set(store.sessions[1].navigations.map(\.url)), [server.url("/a").absoluteString])
        XCTAssertEqual(store.sessions[0].navigations.map(\.phase), [.started, .committed, .finished])
    }

    func testALaterLoadWithoutStartedKeepsTheCurrentVisit() throws {
        let server = try RedirectServer()
        defer { server.stop() }
        let webView = makeWebView()
        _ = track(webView)
        let a = store.startSession(requestedURL: server.url("/a"), authToken: nil)
        webView.load(URLRequest(url: server.url("/a")))
        waitForFinish(of: server.url("/a"))

        webView.load(URLRequest(url: server.url("/c")))
        waitForFinish(of: server.url("/c"))

        XCTAssertEqual(store.sessions.map(\.id), [a])
        XCTAssertEqual(
            Set(store.sessions[0].navigations.map(\.url)),
            [server.url("/a").absoluteString, server.url("/c").absoluteString])
    }

    func testAWebViewRecordsAgainAfterItsVisitIsCleared() throws {
        let server = try RedirectServer()
        defer { server.stop() }
        let webView = makeWebView()
        _ = track(webView)
        webView.load(URLRequest(url: server.url("/a")))
        waitForFinish(of: server.url("/a"))

        store.clear()
        webView.load(URLRequest(url: server.url("/b")))
        waitForFinish(of: server.url("/b"))

        XCTAssertEqual(store.sessions.count, 1)
        XCTAssertEqual(store.sessions[0].requestedURL, server.url("/b").absoluteString)
        XCTAssertEqual(store.sessions[0].navigations.map(\.phase), [.started, .committed, .finished])
    }

    func testAWebViewRecordsAgainAfterItsVisitIsEvicted() throws {
        let server = try RedirectServer()
        defer { server.stop() }
        let webView = makeWebView()
        _ = track(webView)
        webView.load(URLRequest(url: server.url("/a")))
        waitForFinish(of: server.url("/a"))
        let first = try XCTUnwrap(store.sessions.first?.id)

        for index in 0..<WebTrail.maxSessions {
            _ = store.startSession(requestedURL: server.url("/h\(index)"), authToken: nil)
        }
        XCTAssertFalse(store.contains(first))
        webView.load(URLRequest(url: server.url("/h3")))
        let done = expectation(
            for: NSPredicate { _, _ in
                self.visit(requestedPath: "/h3", server: server)?.navigations.last?.phase == .finished
            }, evaluatedWith: nil)
        wait(for: [done], timeout: 60)

        let claimed = try XCTUnwrap(visit(requestedPath: "/h3", server: server))
        XCTAssertEqual(claimed.navigations.map(\.phase), [.started, .committed, .finished])
        XCTAssertEqual(store.sessions.count, WebTrail.maxSessions)
    }

    func testABoundVisitBeatsAnUnboundOneForTheSameURL() throws {
        let server = try RedirectServer()
        defer { server.stop() }
        let webView = makeWebView()
        _ = track(webView)
        let tracker = WebViewTracker.attach(to: WKUserContentController(), store: store)
        tracker.started(url: server.url("/x"), webView: webView)
        let bound = try XCTUnwrap(store.sessions.first?.id)
        let unbound = store.startSession(requestedURL: server.url("/x"), authToken: nil)

        webView.load(URLRequest(url: server.url("/x")))
        let done = expectation(
            for: NSPredicate { _, _ in
                self.store.sessions.first { $0.id == bound }?.navigations.last?.phase == .finished
            }, evaluatedWith: nil)
        wait(for: [done], timeout: 60)

        XCTAssertEqual(store.sessions.first { $0.id == unbound }?.navigations.count, 0)
        XCTAssertEqual(store.sessions.count, 2)
    }

    func testABoundVisitIsNeverClaimedByAnotherWebView() throws {
        let server = try RedirectServer()
        defer { server.stop() }
        let a = makeWebView()
        let b = makeWebView()
        _ = track(a)
        _ = track(b)
        let tracker = WebViewTracker.attach(to: WKUserContentController(), store: store)
        tracker.started(url: server.url("/a"), webView: a)
        let aVisit = try XCTUnwrap(store.sessions.first?.id)
        tracker.started(url: server.url("/b"), webView: b)
        let bVisit = try XCTUnwrap(store.sessions.first?.id)

        a.load(URLRequest(url: server.url("/a")))
        waitForFinish(of: server.url("/a"), visit: aVisit)
        a.load(URLRequest(url: server.url("/b")))
        waitForFinish(of: server.url("/b"), visit: aVisit)

        XCTAssertEqual(store.sessions.count, 2)
        XCTAssertEqual(store.sessions.first { $0.id == bVisit }?.navigations.count, 0)
        XCTAssertEqual(
            Set(store.sessions.first { $0.id == aVisit }?.navigations.map(\.url) ?? []),
            [server.url("/a").absoluteString, server.url("/b").absoluteString])
    }

    func testAnotherWebViewOpensItsOwnVisitForABoundURL() throws {
        let server = try RedirectServer()
        defer { server.stop() }
        let a = makeWebView()
        let b = makeWebView()
        let hostA = track(a)
        _ = track(b)
        let tracker = WebViewTracker.attach(to: WKUserContentController(), store: store)
        tracker.started(url: server.url("/x"), webView: b)
        let bVisit = try XCTUnwrap(store.sessions.first?.id)

        a.load(URLRequest(url: server.url("/x")))
        wait(for: [hostA.finished], timeout: 60)

        XCTAssertEqual(store.sessions.count, 2)
        XCTAssertEqual(store.sessions.first { $0.id == bVisit }?.navigations.count, 0)
    }

    func testURLsMatchAfterNormalising() {
        let pairs = [
            ("https://shop.test", "https://shop.test/"),
            ("https://shop.test/", "https://shop.test"),
            ("HTTPS://Shop.TEST:443/a#top", "https://shop.test/a"),
            ("http://shop.test:80", "http://shop.test/")
        ]
        for (requested, loaded) in pairs {
            let store = WebTrail(fileURL: nil)
            let id = store.startSession(requestedURL: URL(string: requested)!, authToken: nil)
            XCTAssertEqual(store.claimOrOpen(requestedURL: URL(string: loaded)!), id, "\(requested) vs \(loaded)")
        }
        let store = WebTrail(fileURL: nil)
        let id = store.startSession(requestedURL: URL(string: "https://shop.test")!, authToken: nil)
        XCTAssertNotEqual(store.claimOrOpen(requestedURL: URL(string: "https://shop.test:8443/")!, current: UUID()), id)
    }

    func testTheVisitTakesThePageTitle() throws {
        let server = try RedirectServer()
        defer { server.stop() }
        let webView = makeWebView()
        _ = track(webView)
        webView.load(URLRequest(url: server.url("/new")))
        waitForFinish(of: server.url("/new"))
        let titled = expectation(
            for: NSPredicate { _, _ in self.store.sessions.first?.title == "Shop" }, evaluatedWith: nil)
        wait(for: [titled], timeout: 30)

        XCTAssertEqual(store.sessions.first?.title, "Shop")
    }

    func testAnExistingTitleIsKept() throws {
        let server = try RedirectServer()
        defer { server.stop() }
        let webView = makeWebView()
        _ = track(webView)
        let id = store.startSession(requestedURL: server.url("/new"), authToken: nil)
        store.setTitle("Mine", for: id)
        webView.load(URLRequest(url: server.url("/new")))
        waitForFinish(of: server.url("/new"))
        let later = expectation(description: "title settles")
        later.isInverted = true
        wait(for: [later], timeout: 2)

        XCTAssertEqual(store.sessions.first?.title, "Mine")
    }
}
