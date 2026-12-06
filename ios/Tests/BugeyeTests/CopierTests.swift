import XCTest

@testable import Bugeye

final class CopierTests: XCTestCase {
    private var written: [String] = []
    private var confirms = 0

    private func copier(hold: TimeInterval) -> Copier {
        Copier(hold: hold, write: { self.written.append($0) }, confirm: { self.confirms += 1 })
    }

    func testCopyWritesOnceAndConfirms() {
        let copier = copier(hold: 5)
        copier.copy("https://x", as: "URL")
        XCTAssertEqual(written, ["https://x"])
        XCTAssertEqual(confirms, 1)
        XCTAssertTrue(copier.isCopied("URL"))
    }

    func testCheckRevertsAfterTheHold() {
        let copier = copier(hold: 0.04)
        copier.copy("a", as: "URL")
        let done = expectation(description: "reverts")
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) {
            XCTAssertNil(copier.copied)
            done.fulfill()
        }
        wait(for: [done], timeout: 2)
    }

    func testASecondCopyRestartsTheHoldAndMovesTheCheck() {
        let copier = copier(hold: 0.4)
        copier.copy("a", as: "URL")
        let done = expectation(description: "still checked")
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) {
            copier.copy("b", as: "cURL")
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) {
                XCTAssertEqual(copier.copied, "cURL")
                done.fulfill()
            }
        }
        wait(for: [done], timeout: 2)
    }

    func testHoldIsOnePointTwoSeconds() {
        XCTAssertEqual(Motion.copiedHold, 1.2)
    }
}
