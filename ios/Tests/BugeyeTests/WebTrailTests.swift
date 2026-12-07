import XCTest
import WebKit
@testable import Bugeye

final class WebTrailTests: XCTestCase {

    private var fileURL: URL!

    override func setUp() {
        super.setUp()
        fileURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("bugeye-webviews-\(UUID().uuidString).json")
    }

    override func tearDown() {
        try? FileManager.default.removeItem(at: fileURL)
        super.tearDown()
    }

    func testSessionsSurviveARelaunchNewestFirst() {
        let store = WebTrail(fileURL: fileURL)
        settle()
        let first = store.startSession(requestedURL: URL(string: "https://a.test/one")!, authToken: nil)
        let second = store.startSession(requestedURL: URL(string: "https://a.test/two?isapp=true")!, authToken: "jwt")
        store.storage(.set, key: "currentUser", value: "{}", for: second)
        store.navigation("https://a.test/two?isapp=true", phase: .finished, for: second)
        store.flush()

        let relaunched = WebTrail(fileURL: fileURL)
        settle()
        XCTAssertEqual(relaunched.sessions.map(\.id), [second, first])
        XCTAssertNil(relaunched.sessions.first?.authToken, "the token is memory-only")
        XCTAssertEqual(relaunched.sessions.first?.localStorage.first?.key, "currentUser")
        XCTAssertEqual(relaunched.sessions.first?.navigations.first?.phase, .finished)
    }

    func testEachLoadShowsCommittedThenHistoryThenFinished() {
        func visit(_ phases: [NavigationPhase]) -> WebVisit {
            var visit = WebVisit(startedAt: Date(), requestedURL: "https://a.test/x")
            visit.navigations = phases.map {
                WebVisit.Navigation(url: "https://a.test/x", phase: $0, timestamp: Date())
            }
            return visit
        }
        let settled: [NavigationPhase] = [.started, .committed, .historyUpdated, .finished]
        XCTAssertEqual(
            visit([.started, .historyUpdated, .committed, .finished]).navigationsForDisplay().map(\.phase), settled)
        XCTAssertEqual(
            visit([.started, .finished, .historyUpdated, .committed]).navigationsForDisplay().map(\.phase), settled)
        XCTAssertEqual(
            visit([.started, .redirected, .historyUpdated, .committed]).navigationsForDisplay().map(\.phase),
            [.started, .redirected, .committed, .historyUpdated])
        XCTAssertEqual(
            visit([.started, .finished, .committed, .started, .finished, .committed]).navigationsForDisplay()
                .map(\.phase),
            [.started, .committed, .finished, .started, .committed, .finished])
    }

    func testOnePlainLoadCountsAsOnePageLoad() {
        let store = WebTrail(fileURL: fileURL)
        settle()
        let id = store.startSession(requestedURL: URL(string: "https://a.test/x")!, authToken: nil)
        for phase in [NavigationPhase.started, .committed, .finished] {
            store.navigation("https://a.test/x", phase: phase, for: id)
        }
        XCTAssertEqual(store.sessions.first?.navigations.count, 3)
        XCTAssertEqual(store.sessions.first?.pageLoads, 1)
    }

    func testAPageWithoutATitleIsNamedByItsHost() {
        var visit = WebVisit(startedAt: Date(), requestedURL: "https://httpbin.org/forms/post")
        XCTAssertEqual(visit.displayTitle, "httpbin.org")
        visit.title = "Order"
        XCTAssertEqual(visit.displayTitle, "Order")
    }

    func testEmptySectionsCollapseIntoOneLine() {
        var visit = WebVisit(startedAt: Date(), requestedURL: "https://a.test/x")
        XCTAssertEqual(WebVisitDetailView.emptySectionsLine(visit), "No query params, auth token or local storage.")
        visit.authToken = "t"
        visit.localStorage = [.init(operation: .set, key: "k", value: "v", timestamp: Date())]
        XCTAssertEqual(WebVisitDetailView.emptySectionsLine(visit), "No query params.")
        visit.requestedURL = "https://a.test/x?a=1"
        XCTAssertNil(WebVisitDetailView.emptySectionsLine(visit))
    }

    func testSecretsNeverReachTheDisk() throws {
        let store = WebTrail(fileURL: fileURL)
        let id = store.startSession(
            requestedURL: URL(string: "https://a.test/?isapp=1")!, authToken: "jwt-secret-value")
        store.storage(.set, key: "authToken", value: "stored-secret", for: id)
        store.storage(.set, key: "currentUser", value: #"{"id":7,"accessToken":"nested-secret"}"#, for: id)
        store.storage(.set, key: "theme", value: "dark", for: id)
        store.flush()

        XCTAssertEqual(store.sessions.first?.authToken, "jwt-secret-value", "still available in this process")
        XCTAssertEqual(store.sessions.first?.localStorage.first?.value, "stored-secret")
        let onDisk = try String(contentsOf: fileURL, encoding: .utf8)
        for secret in ["jwt-secret-value", "stored-secret", "nested-secret"] {
            XCTAssertFalse(onDisk.contains(secret), secret)
        }
        let relaunched = WebTrail(fileURL: fileURL)
        settle()
        let writes = try XCTUnwrap(relaunched.sessions.first?.localStorage)
        XCTAssertEqual(writes.map(\.value), [Redactor.mask, #"{"id":7,"accessToken":"••••"}"#, "dark"])
    }

    func testABadVisitCostsOnlyItself() throws {
        let doc = #"""
            {"format":"bugeye/web-trail","version":1,"visits":[
              {"id":"6a1f9f0e-0000-4000-8000-000000000001","startedAt":1700000000000,"requestedUrl":"https://a.test",
               "title":"Old","navigations":[],"storage":[],"authToken":"ignored-secret"},
              {"broken":true}]}
            """#
        try Data(doc.utf8).write(to: fileURL)
        let store = WebTrail(fileURL: fileURL)
        settle()
        XCTAssertEqual(store.sessions.map(\.title), ["Old"])
        XCTAssertNil(store.sessions.first?.authToken)
    }

    func testAnUnreadableFileIsSetAsideNotOverwritten() throws {
        let directory = makeTempDirectory()
        let url = directory.appendingPathComponent("web-trail.json")
        try Data("not json".utf8).write(to: url)
        let store = WebTrail(fileURL: url)
        _ = store.startSession(requestedURL: URL(string: "https://a.test")!, authToken: nil)
        settle()
        let aside = try FileManager.default.contentsOfDirectory(atPath: directory.path)
            .filter { $0.hasPrefix("web-trail.json.unreadable-") }
        XCTAssertEqual(aside.count, 1)
        XCTAssertEqual(try String(contentsOf: directory.appendingPathComponent(aside[0]), encoding: .utf8), "not json")
    }

    func testCopyJSONIsMaskedByDefault() throws {
        let store = WebTrail(fileURL: fileURL)
        let id = store.startSession(requestedURL: URL(string: "https://a.test")!, authToken: "jwt-secret-value")
        store.storage(.set, key: "refresh_token", value: "r-secret", for: id)
        let session = try XCTUnwrap(store.sessions.first)

        let masked = WebVisitDetailView.json(session)
        XCTAssertFalse(masked.contains("jwt-secret-value") || masked.contains("r-secret"))
        let unmasked = WebVisitDetailView.json(session, masked: false)
        XCTAssertTrue(unmasked.contains("jwt-secret-value") && unmasked.contains("r-secret"))
    }

    func testOnlyTheLastTwentySessionsAreKept() {
        let store = WebTrail(fileURL: fileURL)
        for index in 1...25 {
            _ = store.startSession(requestedURL: URL(string: "https://a.test/\(index)")!, authToken: nil)
        }
        XCTAssertEqual(store.sessions.count, WebTrail.maxSessions)
        XCTAssertEqual(store.sessions.first?.requestedURL, "https://a.test/25")
        XCTAssertEqual(store.sessions.last?.requestedURL, "https://a.test/6")
    }

    private func visit(_ name: String, writes: Int, valueBytes: Int) -> WebVisit {
        var visit = WebVisit(startedAt: Date(), requestedURL: "https://a.test/\(name)", authToken: nil)
        let value = String(repeating: "x", count: valueBytes)
        visit.localStorage = (0..<writes).map {
            WebVisit.StorageWrite(operation: .set, key: "\(name)\($0)", value: value, timestamp: Date())
        }
        return visit
    }

    func testPersistedTextIsCappedAndTheOldestVisitsGoFirst() throws {
        let visits = (0..<5).map { visit("v\($0)", writes: 100, valueBytes: 32 * 1024 - 100) }
        let kept = WebTrail.capped(visits, toBytes: WebTrail.maxPersistedBytes)
        XCTAssertEqual(kept.map(\.requestedURL), visits.prefix(kept.count).map(\.requestedURL), "the newest are kept")
        XCTAssertLessThan(kept.count, visits.count)
        XCTAssertGreaterThanOrEqual(kept.count, 1)
        let encoded = try kept.reduce(0) { $0 + (try SpecJSON.makeEncoder().encode($1).count) }
        XCTAssertLessThanOrEqual(encoded, WebTrail.maxPersistedBytes)
    }

    func testASmallTrailIsNotTouchedByTheCap() {
        let visits = (0..<3).map { visit("s\($0)", writes: 2, valueBytes: 100) }
        XCTAssertEqual(WebTrail.capped(visits, toBytes: WebTrail.maxPersistedBytes), visits)
    }

    func testOneVisitOverTheCapShedsItsOldestWritesButIsKept() throws {
        let big = visit("big", writes: 200, valueBytes: 32 * 1024 - 100)
        let kept = WebTrail.capped([big, visit("older", writes: 1, valueBytes: 10)], toBytes: 1_000_000)
        XCTAssertEqual(kept.count, 1)
        let writes = try XCTUnwrap(kept.first?.localStorage)
        XCTAssertFalse(writes.isEmpty)
        XCTAssertEqual(writes.last?.key, "big199", "the newest writes stay")
        XCTAssertLessThanOrEqual(try SpecJSON.makeEncoder().encode(try XCTUnwrap(kept.first)).count, 1_000_000)
    }

    func testTheFileOnDiskStaysUnderTheCap() throws {
        let store = WebTrail(fileURL: fileURL)
        settle()
        for index in 0..<8 {
            let id = store.startSession(requestedURL: URL(string: "https://a.test/\(index)")!, authToken: nil)
            for write in 0..<100 {
                store.storage(.set, key: "k\(write)", value: String(repeating: "y", count: 30_000), for: id)
            }
        }
        store.flush()
        let size = try FileManager.default.attributesOfItem(atPath: fileURL.path)[.size] as? Int ?? 0
        XCTAssertGreaterThan(size, 0)
        XCTAssertLessThanOrEqual(size, WebTrail.maxPersistedBytes + 4096, "the envelope adds a few bytes")
    }

    func testRepeatedNavigationInTheSamePhaseIsDeduplicated() {
        let store = WebTrail(fileURL: fileURL)
        let id = store.startSession(requestedURL: URL(string: "https://a.test")!, authToken: nil)
        store.navigation("https://a.test", phase: .started, for: id)
        store.navigation("https://a.test", phase: .started, for: id)
        store.navigation("https://a.test", phase: .finished, for: id)
        XCTAssertEqual(store.sessions.first?.navigations.map(\.phase), [.started, .finished])
    }

    func testEntriesPerSessionAreCapped() {
        let store = WebTrail(fileURL: fileURL)
        let id = store.startSession(requestedURL: URL(string: "https://a.test")!, authToken: nil)
        for index in 1...(WebTrail.maxEntriesPerSession + 3) {
            store.storage(.set, key: "k\(index)", value: "v", for: id)
        }
        XCTAssertEqual(store.sessions.first?.localStorage.count, WebTrail.maxEntriesPerSession)
        XCTAssertEqual(store.sessions.first?.localStorage.first?.key, "k4")
    }

    func testQueryParamsAreRawAndStopAtTheFragment() {
        let params = QueryParams.parameters(in: "https://a.test/p?isapp=true&next=%2Fhome&flag#section?x=1")
        XCTAssertEqual(params.map(\.key), ["isapp", "next", "flag"])
        XCTAssertEqual(params.map(\.value), ["true", "%2Fhome", ""])
        XCTAssertTrue(QueryParams.parameters(in: "https://a.test/p").isEmpty)
    }

    func testCopyJSONCollapsesWrites() throws {
        let store = WebTrail(fileURL: fileURL)
        let id = store.startSession(requestedURL: URL(string: "https://a.test")!, authToken: nil)
        store.storage(.set, key: "a", value: "1", for: id)
        store.storage(.clear, key: nil, value: nil, for: id)
        store.storage(.set, key: "b", value: "2", for: id)
        store.storage(.set, key: "b", value: "3", for: id)
        let session = try XCTUnwrap(store.sessions.first)
        let json = try XCTUnwrap(
            JSONSerialization.jsonObject(with: Data(WebVisitDetailView.json(session).utf8)) as? [String: Any])
        XCTAssertEqual(json["localStorage"] as? [String: String], ["b": "3"])
    }

    /// Reports `didFinish` so the test runs its script only on a loaded page.
    private final class LoadWaiter: NSObject, WKNavigationDelegate {
        let loaded: XCTestExpectation
        init(_ loaded: XCTestExpectation) { self.loaded = loaded }
        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) { loaded.fulfill() }
        func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
            XCTFail("navigation failed: \(error)")
            loaded.fulfill()
        }
        func webView(
            _ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error
        ) {
            XCTFail("provisional navigation failed: \(error)")
            loaded.fulfill()
        }
    }

    @MainActor
    func testAttachingTwiceToOneControllerReusesTheTracker() {
        let store = WebTrail(fileURL: fileURL)
        let controller = WKUserContentController()
        let first = WebViewTracker.attach(to: controller, store: store)
        let second = WebViewTracker.attach(to: controller, store: store)
        XCTAssertTrue(first === second)
        XCTAssertEqual(controller.userScripts.count, 1)
    }

    @MainActor
    func testStartedOpensAVisitWithAttributes() {
        let store = WebTrail(fileURL: fileURL)
        let tracker = WebViewTracker.attach(to: WKUserContentController(), store: store)
        tracker.started(url: URL(string: "https://bugeye.test/")!, authToken: "secret", attributes: ["flow": "bat"])
        drainMain()
        XCTAssertEqual(store.sessions.first?.attributes, ["flow": "bat"])
        XCTAssertEqual(store.sessions.first?.authToken, "secret")
    }

    // Cold simulator: WebContent can take ages to launch, so wait on didFinish, never a delay.
    @MainActor
    func testInjectedScriptReportsLocalStorageWritesFromARealPage() {
        let store = WebTrail(fileURL: fileURL)
        settle()
        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = .nonPersistent()
        let tracker = WebViewTracker.attach(to: configuration.userContentController, store: store)
        let webView = makeVisibleWebView(configuration: configuration)
        let page = URL(string: "https://bugeye.test/")!
        tracker.started(url: page, authToken: nil)

        let loaded = expectation(description: "page loaded")
        let waiter = LoadWaiter(loaded)
        webView.navigationDelegate = waiter
        webView.loadHTMLString("<html><body></body></html>", baseURL: page)
        wait(for: [loaded], timeout: 60)

        let script = """
              localStorage.setItem('currentUser', '{"id":7}');
              sessionStorage.setItem('ignored', 'x');
              localStorage.removeItem('currentUser');
              localStorage.setItem('stepDone', '1');
              document.title = localStorage.getItem('stepDone') === '1' ? 'write-kept' : 'write-lost';
              var result = document.title;
              localStorage.clear();
              result;
            """
        let evaluated = expectation(description: "script evaluated")
        var title: String?
        var scriptError: Error?
        webView.evaluateJavaScript(script) { value, error in
            title = value as? String
            scriptError = error
            evaluated.fulfill()
        }
        wait(for: [evaluated], timeout: 30)
        XCTAssertNil(scriptError)

        let predicate = NSPredicate { _, _ in (store.sessions.first?.localStorage.count ?? 0) >= 4 }
        wait(for: [XCTNSPredicateExpectation(predicate: predicate, object: nil)], timeout: 30)

        let writes = store.sessions.first?.localStorage ?? []
        XCTAssertEqual(writes.map(\.operation), [.set, .remove, .set, .clear])
        XCTAssertEqual(writes.first?.value, #"{"id":7}"#)
        XCTAssertFalse(writes.contains { $0.key == "ignored" }, "sessionStorage must not be reported")
        XCTAssertEqual(title, "write-kept", "the wrapped setItem must still store the value")
        withExtendedLifetime(waiter) {}
    }
}
