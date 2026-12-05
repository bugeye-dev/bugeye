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

    @MainActor
    func testLinksFromTheInstalledConfigAreKept() {
        defer { BugeyeHub.resetForTesting() }
        let refused = BuildEnvironment(isSimulator: false, hasEmbeddedProvisioningProfile: false, receiptFileName: "receipt")
        BugeyeHub.environmentProvider = { refused }
        Bugeye.install { $0.links = [DevLink(title: "Home", url: "myapp://home")]; $0.probeHosts = ["example.test"] }
        XCTAssertEqual(BugeyeHub.config.links, [DevLink(title: "Home", url: "myapp://home")])
        XCTAssertEqual(BugeyeHub.config.probeHosts, ["example.test"])
    }
}
