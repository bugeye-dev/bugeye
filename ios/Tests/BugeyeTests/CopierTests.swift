import XCTest

@testable import Bugeye

final class CopierTests: XCTestCase {
    private var written: [String] = []
    private var confirms = 0
    private var resets: [(hold: TimeInterval, item: DispatchWorkItem)] = []

    // Resets run when a test says so, not on the clock.
    private func copier(hold: TimeInterval) -> Copier {
        Copier(
            hold: hold, write: { self.written.append($0) }, confirm: { self.confirms += 1 },
            schedule: { self.resets.append(($0, $1)) })
    }

    func testCopyWritesOnceAndConfirms() {
        let copier = copier(hold: 5)
        copier.copy("https://x", as: "URL")
        XCTAssertEqual(written, ["https://x"])
        XCTAssertEqual(confirms, 1)
        XCTAssertTrue(copier.isCopied("URL"))
    }

    func testCheckRevertsAfterTheHold() {
        let copier = copier(hold: 0.4)
        copier.copy("a", as: "URL")
        XCTAssertEqual(resets.map(\.hold), [0.4])
        resets[0].item.perform()
        XCTAssertNil(copier.copied)
    }

    func testASecondCopyRestartsTheHoldAndMovesTheCheck() {
        let copier = copier(hold: 0.4)
        copier.copy("a", as: "URL")
        copier.copy("b", as: "cURL")
        XCTAssertEqual(resets.map(\.hold), [0.4, 0.4])
        resets[0].item.perform()
        XCTAssertEqual(copier.copied, "cURL", "the first hold no longer clears the check")
        resets[1].item.perform()
        XCTAssertNil(copier.copied)
    }

    func testTheDefaultScheduleStillClearsTheCheck() {
        let copier = Copier(hold: 0.01, write: { _ in }, confirm: {})
        copier.copy("a", as: "URL")
        let cleared = expectation(for: NSPredicate { _, _ in copier.copied == nil }, evaluatedWith: nil)
        wait(for: [cleared], timeout: 30)
    }

    func testHoldIsOnePointTwoSeconds() {
        XCTAssertEqual(Motion.copiedHold, 1.2)
    }
}
