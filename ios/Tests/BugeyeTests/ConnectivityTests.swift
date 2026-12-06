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
}
