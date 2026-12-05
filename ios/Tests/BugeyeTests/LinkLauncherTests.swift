import XCTest
@testable import Bugeye

final class LinkLauncherTests: XCTestCase {

    func testURLWithoutParams() {
        XCTAssertEqual(LinkLauncherView.url(base: "myapp://home", params: "")?.absoluteString, "myapp://home")
        XCTAssertEqual(LinkLauncherView.url(base: "myapp://home", params: "   ")?.absoluteString, "myapp://home")
    }

    func testLeadingQuestionMarkOrAmpersandIsStripped() {
        XCTAssertEqual(
            LinkLauncherView.url(base: "myapp://detail", params: "?id=12")?.absoluteString,
            "myapp://detail?id=12")
        XCTAssertEqual(
            LinkLauncherView.url(base: "myapp://detail", params: "&&id=12&x=1")?.absoluteString,
            "myapp://detail?id=12&x=1")
    }

    func testParamsAreAppendedToAnExistingQuery() {
        XCTAssertEqual(
            LinkLauncherView.url(base: "myapp://detail?tab=2", params: "id=12")?.absoluteString,
            "myapp://detail?tab=2&id=12")
    }

    @MainActor
    func testProbeHostsStayInTheInstalledConfig() {
        defer { BugeyeHub.resetForTesting() }
        let refused = BuildEnvironment(
            isSimulator: false, hasEmbeddedProvisioningProfile: false, receiptFileName: "receipt")
        BugeyeHub.environmentProvider = { refused }
        Bugeye.install { $0.probeHosts = ["example.test"] }
        XCTAssertEqual(BugeyeHub.config.probeHosts, ["example.test"])
    }

    func testSetLinksReplacesTheList() {
        defer { BugeyeHub.resetForTesting() }
        let home = DevLink(title: "Home", url: "myapp://home")
        let cart = DevLink(title: "Cart", url: "myapp://cart")
        Bugeye.setLinks([home])
        XCTAssertEqual(LinkBook.links, [home])
        Bugeye.setLinks([cart, home])
        XCTAssertEqual(LinkBook.links, [cart, home])
        Bugeye.setLinks([])
        XCTAssertEqual(LinkBook.links, [])
    }

    func testSetLinksFromManyThreads() {
        defer { BugeyeHub.resetForTesting() }
        DispatchQueue.concurrentPerform(iterations: 200) { i in
            Bugeye.setLinks([DevLink(title: "L\(i)", url: "myapp://\(i)")])
            _ = LinkBook.links
        }
        XCTAssertEqual(LinkBook.links.count, 1)
    }

    func testSetLinksIsIgnoredInARefusedBuild() {
        defer { BugeyeHub.resetForTesting() }
        let refused = BuildEnvironment(
            isSimulator: false, hasEmbeddedProvisioningProfile: false, receiptFileName: "receipt")
        BugeyeHub.environmentProvider = { refused }
        Bugeye.setLinks([DevLink(title: "Home", url: "myapp://home")])
        XCTAssertEqual(LinkBook.links, [])
    }
}
