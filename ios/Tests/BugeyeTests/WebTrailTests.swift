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
        let first = store.startSession(requestedURL: URL(string: "https://a.test/one")!, authToken: nil)
        let second = store.startSession(requestedURL: URL(string: "https://a.test/two?isapp=true")!, authToken: "jwt")
        store.storage(.set, key: "currentUser", value: "{}", for: second)
        store.navigation("https://a.test/two?isapp=true", phase: .finished, for: second)
        store.flush()

        let relaunched = WebTrail(fileURL: fileURL)
        XCTAssertEqual(relaunched.sessions.map(\.id), [second, first])
        XCTAssertEqual(relaunched.sessions.first?.authToken, "jwt")
        XCTAssertEqual(relaunched.sessions.first?.localStorage.first?.key, "currentUser")
        XCTAssertEqual(relaunched.sessions.first?.navigations.first?.phase, .finished)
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

    func testRepeatedNavigationInTheSamePhaseIsDeduplicated() {
        let store = WebTrail(fileURL: fileURL)
        let id = store.startSession(requestedURL: URL(string: "https://a.test")!, authToken: nil)
        store.navigation("https://a.test", phase: .requested, for: id)
        store.navigation("https://a.test", phase: .requested, for: id)
        store.navigation("https://a.test", phase: .finished, for: id)
        XCTAssertEqual(store.sessions.first?.navigations.map(\.phase), [.requested, .finished])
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
        let json = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(WebVisitDetailView.json(session).utf8)) as? [String: Any])
        XCTAssertEqual(json["localStorage"] as? [String: String], ["b": "3"])
    }

    /// The injected script is the whole capture mechanism, so run it in a real web view: it must
    /// report localStorage writes, ignore sessionStorage, and never stop the write itself.
    func testInjectedScriptReportsLocalStorageWritesFromARealPage() {
        let store = WebTrail(fileURL: fileURL)
        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = .nonPersistent()
        let tracker = WebViewTracker.attach(to: configuration.userContentController, store: store)
        let webView = WKWebView(frame: .zero, configuration: configuration)
        let page = URL(string: "https://bugeye.test/")!
        tracker.started(url: page, authToken: nil)

        let html = """
        <script>
          localStorage.setItem('currentUser', '{"id":7}');
          sessionStorage.setItem('ignored', 'x');
          localStorage.removeItem('currentUser');
          localStorage.setItem('stepDone', '1');
          document.title = localStorage.getItem('stepDone') === '1' ? 'write-kept' : 'write-lost';
          localStorage.clear();
        </script>
        """
        webView.loadHTMLString(html, baseURL: page)

        let predicate = NSPredicate { _, _ in (store.sessions.first?.localStorage.count ?? 0) >= 4 }
        wait(for: [XCTNSPredicateExpectation(predicate: predicate, object: nil)], timeout: 10)

        let writes = store.sessions.first?.localStorage ?? []
        XCTAssertEqual(writes.map(\.operation), [.set, .remove, .set, .clear])
        XCTAssertEqual(writes.first?.value, #"{"id":7}"#)
        XCTAssertFalse(writes.contains { $0.key == "ignored" }, "sessionStorage must not be reported")
        XCTAssertEqual(webView.title, "write-kept", "the wrapped setItem must still store the value")
    }
}
