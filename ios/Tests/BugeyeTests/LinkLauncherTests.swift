import XCTest
@testable import Bugeye

final class LinkLauncherTests: XCTestCase {

    func testURLWithoutParams() {
        XCTAssertEqual(LinkLauncherView.url(base: "myapp://home", params: "")?.absoluteString, "myapp://home")
        XCTAssertEqual(LinkLauncherView.url(base: "myapp://home", params: "   ")?.absoluteString, "myapp://home")
    }

    func testLeadingQuestionMarkOrAmpersandIsStripped() {
        XCTAssertEqual(LinkLauncherView.url(base: "myapp://detail", params: "?id=12")?.absoluteString,
                       "myapp://detail?id=12")
        XCTAssertEqual(LinkLauncherView.url(base: "myapp://detail", params: "&&id=12&x=1")?.absoluteString,
                       "myapp://detail?id=12&x=1")
    }

    func testParamsAreAppendedToAnExistingQuery() {
        XCTAssertEqual(LinkLauncherView.url(base: "myapp://detail?tab=2", params: "id=12")?.absoluteString,
                       "myapp://detail?tab=2&id=12")
    }

    func testRegisteredLinksAreKept() {
        let previous = BugeyeConfig.shared.links
        defer { BugeyeConfig.shared.links = previous }
        Bugeye.setLinks([DevLink(title: "Home", url: "myapp://home")])
        XCTAssertEqual(BugeyeConfig.shared.links, [DevLink(title: "Home", url: "myapp://home")])
    }
}
