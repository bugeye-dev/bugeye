import XCTest

@testable import Bugeye

final class ToolCallsTests: XCTestCase {
    private struct Described: LocalizedError {
        var errorDescription: String? { "Session expired" }
    }

    private struct Silent: Error {}

    private enum Thrown: Error { case always }

    private func info(_ value: @escaping @Sendable () async throws -> String?) -> ToolItem {
        ToolItem(id: "i", title: "I", section: "App", kind: .info(secret: false, value: value))
    }

    func testAnErrorShowsItsMessageOrElseItsType() {
        XCTAssertEqual(ToolCalls.message(for: Described()), "Session expired")
        XCTAssertEqual(ToolCalls.message(for: Silent()), "Silent")
        XCTAssertEqual(ToolCalls.message(for: Thrown.always), "Thrown")
        XCTAssertEqual(
            ToolCalls.message(for: NSError(domain: "app", code: 3, userInfo: [NSLocalizedDescriptionKey: "No user"])),
            "No user")
        XCTAssertEqual(ToolCalls.message(for: URLError(.timedOut)), URLError(.timedOut).localizedDescription)
    }

    func testAnInfoValueIsReadOffTheMainThread() async {
        let outcome = await ToolCalls.read(info { pthread_main_np() != 0 ? "main" : "background" })
        XCTAssertEqual(outcome, .value("background"))
    }

    func testAnInfoValueTimesOutAfterTwoSeconds() async {
        let started = Date()
        let outcome = await ToolCalls.read(
            info {
                try await Task.sleep(nanoseconds: 10_000_000_000)
                return "late"
            })
        let elapsed = Date().timeIntervalSince(started)
        XCTAssertEqual(outcome, .timedOut)
        XCTAssertGreaterThanOrEqual(elapsed, 1.9)
        XCTAssertLessThan(elapsed, 4)
    }

    func testTheLimitHoldsEvenWhenTheCodeIgnoresCancellation() async {
        let started = Date()
        let outcome = await ToolCalls.start(limit: 0.2) { () -> String in
            usleep(1_000_000)
            return "late"
        }.value()
        XCTAssertEqual(outcome, .timedOut)
        XCTAssertLessThan(Date().timeIntervalSince(started), 0.9)
    }

    func testAnInfoReturningNilIsAValue() async {
        let outcome = await ToolCalls.read(info { nil })
        XCTAssertEqual(outcome, .value(nil))
    }

    func testAnActionShowsItsTextOrDone() async {
        let done = await ToolCalls.run { nil }
        XCTAssertEqual(done, .init(succeeded: true, message: "Done"))
        let text = await ToolCalls.run { "Logged out" }
        XCTAssertEqual(text, .init(succeeded: true, message: "Logged out"))
    }

    func testAFormResultKeepsItsKindAndBody() async {
        func form(_ submit: @escaping @Sendable ([String: String]) async throws -> FormResult) -> ToolForm {
            ToolForm(fields: [], submitLabel: "Submit", submit: submit)
        }
        let success = await ToolCalls.submit(form { _ in .success() }, values: [:])
        XCTAssertEqual(success, .init(succeeded: true, message: "Done"))
        let error = await ToolCalls.submit(form { _ in .error("No such order", body: "{}") }, values: [:])
        XCTAssertEqual(error, .init(succeeded: false, message: "No such order", body: "{}"))
        let echoed = await ToolCalls.submit(form { .success($0["a"], body: nil) }, values: ["a": "1"])
        XCTAssertEqual(echoed.message, "1")
    }

    func testAPendingOutcomeCanBeAwaitedFromABackgroundThread() {
        let done = expectation(description: "waited")
        DispatchQueue.global().async {
            let outcome = ToolCalls.start(limit: nil) { "x" }.wait()
            XCTAssertEqual(outcome, .value("x"))
            done.fulfill()
        }
        wait(for: [done], timeout: 5)
    }

    // MARK: A thrown error never escapes

    func testAThrowingInfoBecomesAFailure() async {
        let outcome = await ToolCalls.read(info { throw Described() })
        XCTAssertEqual(outcome, .failed("Session expired"))
    }

    func testAThrowingChoiceBecomesAFailure() async {
        let choice = ToolItem(
            id: "env", title: "Env", section: "App",
            kind: .choice(options: ["A"], note: nil, current: { throw Silent() }, select: { _ in throw Described() }))
        let outcome = await ToolCalls.read(choice)
        XCTAssertEqual(outcome, .failed("Silent"))
        guard case .choice(_, _, _, let select) = choice.kind else { return XCTFail() }
        let message = await MainActor.run { ToolCalls.select("A", with: select) }
        XCTAssertEqual(message, "Session expired")
    }

    @MainActor
    func testChoiceSelectRunsOnTheMainThread() {
        var onMain = false
        let message = ToolCalls.select("A") { _ in onMain = Thread.isMainThread }
        XCTAssertNil(message)
        XCTAssertTrue(onMain)
    }

    func testAThrowingActionBecomesAFailure() async {
        let result = await ToolCalls.run { throw Thrown.always }
        XCTAssertEqual(result, .init(succeeded: false, message: "Thrown"))
    }

    func testAThrowingFormBecomesAFailureWithoutABody() async {
        let form = ToolForm(fields: [], submitLabel: "Submit", submit: { _ in throw Described() })
        let result = await ToolCalls.submit(form, values: [:])
        XCTAssertEqual(result, .init(succeeded: false, message: "Session expired", body: nil))
    }
}
