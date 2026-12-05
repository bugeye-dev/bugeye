import XCTest
@testable import Bugeye

/// Storage robustness: edits that outlive a slow load, files that cannot be read, content this build
/// does not understand, coalesced writes, and the release guard on the public facade.
final class StorageRobustnessTests: XCTestCase {

    override func setUp() {
        super.setUp()
        BugeyeHub.resetForTesting()
    }

    override func tearDown() {
        SpecFile.accessObserver = nil
        BugeyeHub.resetForTesting()
        super.tearDown()
    }

    // MARK: - M2-02 release guard on the facade

    func testARefusedBuildTouchesNoStoreAndNoDisk() {
        BugeyeHub.environmentProvider = {
            BuildEnvironment(isSimulator: false, hasEmbeddedProvisioningProfile: false, receiptFileName: "receipt")
        }
        XCTAssertFalse(BugeyeHub.isAllowedInThisBuild)
        let crashesBefore = CrashLog.shared.records.count
        let eventsBefore = EventLog.shared.records.count
        let linksBefore = BugeyeConfig.shared.links
        settle()

        let lock = NSLock()
        var accessed: [URL] = []
        SpecFile.accessObserver = { url in lock.lock(); accessed.append(url); lock.unlock() }

        Bugeye.registerFlags([Flag(key: "f", title: "F", defaultValue: true)])
        XCTAssertTrue(Bugeye.isEnabled("f"), "the registered default")
        Bugeye.setFlag("f", enabled: false)
        XCTAssertTrue(Bugeye.isEnabled("f"), "setFlag did nothing")
        XCTAssertFalse(Bugeye.isEnabled("never-registered"))
        Bugeye.logCrash(type: "T", message: "m")
        Bugeye.logCrash(NSError(domain: "d", code: 1))
        Bugeye.logBreadcrumb("b")
        Bugeye.logEvent("e")
        Bugeye.logSdkEvent(sdk: "S", name: "n")
        Bugeye.setGlobalProperties(["a": 1])
        Bugeye.setLinks([DevLink(title: "t", url: "app://x")])
        Bugeye.setProbeHosts(["example.test"])
        Bugeye.markFullyDrawn()
        Bugeye.close()
        settle()

        lock.lock(); defer { lock.unlock() }
        XCTAssertEqual(accessed, [], "no file was read or written")
        XCTAssertEqual(CrashLog.shared.records.count, crashesBefore)
        XCTAssertEqual(EventLog.shared.records.count, eventsBefore)
        XCTAssertEqual(BugeyeConfig.shared.links, linksBefore)
        XCTAssertFalse(FlagBoard.shared.flags.contains { $0.key == "f" })
    }

    func testTheGuardResultIsCachedButTheOverrideStillApplies() {
        var asked = 0
        BugeyeHub.environmentProvider = {
            asked += 1
            return BuildEnvironment(isSimulator: false, hasEmbeddedProvisioningProfile: false, receiptFileName: "receipt")
        }
        let previous = BugeyeConfig.shared.allowsAppStoreBuilds
        defer { BugeyeConfig.shared.allowsAppStoreBuilds = previous }
        for _ in 0..<5 { _ = BugeyeHub.isAllowedInThisBuild }
        XCTAssertEqual(asked, 1)
        BugeyeConfig.shared.allowsAppStoreBuilds = true
        XCTAssertTrue(BugeyeHub.isAllowedInThisBuild)
        XCTAssertEqual(asked, 1)
    }

}
