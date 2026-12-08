import XCTest

@testable import Bugeye

final class ToolRunsTests: XCTestCase {
    func testASecretShowsOnlyItsLastFourCharactersFromEight() {
        XCTAssertEqual(ToolItem.secretPreview("e3b0c44298fc1c14"), "••••1c14")
        XCTAssertEqual(ToolItem.secretPreview("abcdefgh"), "••••efgh")
        XCTAssertEqual(ToolItem.secretPreview("abcdefg"), "••••")
        XCTAssertEqual(ToolItem.secretPreview(""), "••••")
    }

    private func finished(_ runs: ToolRuns, _ id: String) {
        let done = expectation(description: "finished")
        func poll() {
            if runs.isRunning(id) {
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.01, execute: poll)
            } else {
                done.fulfill()
            }
        }
        poll()
        wait(for: [done], timeout: 5)
    }

    func testOneRunAtATime() {
        let runs = ToolRuns()
        let page = UUID()
        runs.show(["sync"], on: page)
        XCTAssertTrue(runs.start("sync") { .init(succeeded: true, message: "first") })
        XCTAssertFalse(runs.start("sync") { .init(succeeded: true, message: "second") })
        finished(runs, "sync")
        XCTAssertEqual(runs.state("sync"), .finished(.init(succeeded: true, message: "first")))
    }

    func testAResultLivesOnlyWhileAPageShowsIt() {
        let runs = ToolRuns()
        let page = UUID()
        runs.show(["sync"], on: page)
        runs.start("sync") { .init(succeeded: true, message: "Done") }
        finished(runs, "sync")
        XCTAssertNotNil(runs.state("sync"))
        runs.close(page)
        XCTAssertNil(runs.state("sync"))
    }

    func testARunThatEndsAfterItsPageClosedLeavesNothing() {
        let runs = ToolRuns()
        let page = UUID()
        runs.show(["sync"], on: page)
        runs.start("sync") {
            try? await Task.sleep(nanoseconds: 50_000_000)
            return .init(succeeded: true, message: "Done")
        }
        runs.close(page)
        XCTAssertTrue(runs.isRunning("sync"), "closing a page doesn't stop the app's code")
        finished(runs, "sync")
        XCTAssertNil(runs.state("sync"))
    }
}
