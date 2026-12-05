import XCTest
@testable import Bugeye

final class FlagBoardTests: XCTestCase {

    private var board: FlagBoard!

    override func setUp() {
        super.setUp()
        board = FlagBoard(fileURL: makeTempDirectory().appendingPathComponent("flags.json"))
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

extension FlagBoardTests {
    func testOverridesSurviveARelaunchAsSpecJSON() throws {
        let url = makeTempDirectory().appendingPathComponent("flags.json")
        let first = FlagBoard(fileURL: url)
        first.set("new_checkout", enabled: true)
        first.set("dark_mode_v2", enabled: false)
        settle()

        let object = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
        XCTAssertEqual(object["format"] as? String, "bugeye/flags")
        XCTAssertEqual(object["version"] as? Int, 1)
        XCTAssertEqual(object["overrides"] as? [String: Bool], ["new_checkout": true, "dark_mode_v2": false])

        let relaunched = FlagBoard(fileURL: url)
        XCTAssertTrue(relaunched.isEnabled("new_checkout"))
        XCTAssertFalse(relaunched.isEnabled("dark_mode_v2"))
    }
}
