import XCTest
@testable import Bugeye

final class ReasonPhraseTests: XCTestCase {
    func testStandardCodesUseTheRegistryPhrase() {
        XCTAssertEqual(ReasonPhrase.of(200), "OK")
        XCTAssertEqual(ReasonPhrase.of(201), "Created")
        XCTAssertEqual(ReasonPhrase.of(204), "No Content")
        XCTAssertEqual(ReasonPhrase.of(301), "Moved Permanently")
        XCTAssertEqual(ReasonPhrase.of(404), "Not Found")
        XCTAssertEqual(ReasonPhrase.of(418), "I'm a Teapot")
        XCTAssertEqual(ReasonPhrase.of(429), "Too Many Requests")
        XCTAssertEqual(ReasonPhrase.of(500), "Internal Server Error")
        XCTAssertEqual(ReasonPhrase.of(503), "Service Unavailable")
    }

    func testUnknownCodesFallBackToTheirClass() {
        XCTAssertEqual(ReasonPhrase.of(599), "Server error")
        XCTAssertEqual(ReasonPhrase.of(299), "Success")
        XCTAssertEqual(ReasonPhrase.of(499), "Client error")
        XCTAssertEqual(ReasonPhrase.of(999), "Unknown status")
    }
}
