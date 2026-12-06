import XCTest

@testable import Bugeye

final class DisclosureTests: XCTestCase {
    func testSectionsPastFiftyChildrenOpenAtOnce() {
        XCTAssertEqual(Disclosure.instantAbove, 50)
    }

    func testToggleRunsTheChangeOnce() {
        var runs = 0
        Disclosure.toggle(children: 3, reduced: false) { runs += 1 }
        Disclosure.toggle(children: 51, reduced: false) { runs += 1 }
        Disclosure.toggle(children: 3, reduced: true) { runs += 1 }
        XCTAssertEqual(runs, 3)
    }
}
