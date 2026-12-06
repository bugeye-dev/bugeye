import XCTest

@testable import Bugeye

final class ConnectivityTests: XCTestCase {
    func testAShortURLDropsTheSlashOfARootURL() {
        XCTAssertEqual(DialDescriber.shortURL(URL(string: "https://a.test/")), "a.test")
        XCTAssertEqual(DialDescriber.shortURL(URL(string: "https://a.test")), "a.test")
        XCTAssertEqual(DialDescriber.shortURL(URL(string: "https://a.test/v1/ping?sig=secret")), "a.test/ping")
        XCTAssertEqual(DialDescriber.shortURL(nil), "?")
    }

    func testMetricsThatArriveAfterTheOutcomeAreStillAttached() async {
        let sink = ConnectivityProbe.MetricsSink(grace: 5)
        let metrics = URLSessionTaskMetrics()
        sink.complete(status: 204, error: nil)
        DispatchQueue.global().asyncAfter(deadline: .now() + 0.6) {
            sink.urlSession(
                .shared, task: URLSession.shared.dataTask(with: URL(string: "https://a.test")!),
                didFinishCollecting: metrics)
        }
        let result = await sink.result()
        XCTAssertEqual(result.status, 204)
        XCTAssertTrue(result.metrics === metrics, "a late callback must not be lost to a fixed wait")
    }

    func testTheOutcomeIsStillDeliveredWhenMetricsNeverCome() async {
        let sink = ConnectivityProbe.MetricsSink(grace: 0.2)
        sink.complete(status: 200, error: nil)
        let result = await sink.result()
        XCTAssertEqual(result.status, 200)
        XCTAssertNil(result.metrics)
    }

    private func attempt(_ index: Int, ip: String, error: String?) -> ProbeAttempt {
        ProbeAttempt(
            index: index, kind: .perIP, target: ip, remoteIP: ip, ok: error == nil, detail: "", error: error, ms: 5)
    }

    func testIdenticalFailuresFoldIntoOneRowAndALoneFailureStaysSingle() {
        let down = "This network has no route to the server."
        let attempts = [
            attempt(1, ip: "2001:db8::1", error: down), attempt(2, ip: "2001:db8::2", error: down),
            attempt(3, ip: "2001:db8::1", error: down), attempt(4, ip: "203.0.113.5", error: nil),
            attempt(5, ip: "203.0.113.5", error: "Timed out.")
        ]
        let items = ProbeItem.items(attempts)
        XCTAssertEqual(items.count, 3)
        XCTAssertEqual(items[0].groupTitle, "This network has no route to the server · IPv6 · 2 addresses · 3 attempts")
        guard case .single = items[1], case .single = items[2] else { return XCTFail("expected singles") }
    }
}
