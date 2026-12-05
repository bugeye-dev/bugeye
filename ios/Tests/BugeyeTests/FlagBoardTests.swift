import XCTest
@testable import Bugeye

final class FlagBoardTests: XCTestCase {

    private var defaults: UserDefaults!
    private var board: FlagBoard!

    override func setUp() {
        super.setUp()
        defaults = UserDefaults(suiteName: "bugeye.tests.\(UUID().uuidString)")
        board = FlagBoard(defaults: defaults)
    }

    private func drainMain() {
        let drained = expectation(description: "main queue drained")
        DispatchQueue.main.async { drained.fulfill() }
        wait(for: [drained], timeout: 2)
    }

    func testDefaultValueIsUsedUntilChanged() {
        board.register([Flag(key: "newHome", title: "New home", defaultValue: true),
                        Flag(key: "oldHome", title: "Old home")])
        drainMain()
        XCTAssertTrue(board.isEnabled("newHome"))
        XCTAssertFalse(board.isEnabled("oldHome"))
        XCTAssertFalse(board.isEnabled("unknown"))

        board.set("newHome", enabled: false)
        board.set("oldHome", enabled: true)
        XCTAssertFalse(board.isEnabled("newHome"))
        XCTAssertTrue(board.isEnabled("oldHome"))
    }

    func testRegisteringAKeyAgainReplacesIt() {
        board.register([Flag(key: "a", title: "First")])
        board.register([Flag(key: "a", title: "Second")])
        drainMain()
        XCTAssertEqual(board.flags.map(\.title), ["Second"])
    }

    func testResetRestoresDefaults() {
        board.register([Flag(key: "a", title: "A", defaultValue: true)])
        drainMain()
        board.set("a", enabled: false)
        board.reset()
        XCTAssertTrue(board.isEnabled("a"))
    }
}
