import XCTest
@testable import Bugeye

final class FlagsListenerTests: XCTestCase {

    override func setUp() {
        super.setUp()
        BugeyeHub.resetForTesting()
    }

    override func tearDown() {
        BugeyeHub.resetForTesting()
        super.tearDown()
    }

    func testListenerHearsToggles() {
        let key = "listener-\(UUID().uuidString)"
        Bugeye.registerFlags([Flag(key: key, title: "L")])
        var calls = 0
        let observation = Bugeye.addFlagsListener { calls += 1 }
        Bugeye.setFlag(key, enabled: true)
        drainMain()
        XCTAssertEqual(calls, 1)
        observation.cancel()
        Bugeye.setFlag(key, enabled: false)
        drainMain()
        XCTAssertEqual(calls, 1, "cancelled")
    }

    func testDroppingTheObservationCancelsIt() {
        let key = "dropped-\(UUID().uuidString)"
        var calls = 0
        var observation: FlagsObservation? = Bugeye.addFlagsListener { calls += 1 }
        XCTAssertNotNil(observation)
        observation = nil
        Bugeye.setFlag(key, enabled: true)
        drainMain()
        XCTAssertEqual(calls, 0)
    }

    func testCancelTwiceIsHarmless() {
        let observation = Bugeye.addFlagsListener { }
        observation.cancel()
        observation.cancel()
    }

    func testIsInstalledFollowsInstall() {
        XCTAssertFalse(Bugeye.isInstalled)
        BugeyeHub.environmentProvider = {
            BuildEnvironment(isSimulator: false, hasEmbeddedProvisioningProfile: false, receiptFileName: "receipt")
        }
        BugeyeHub.install(config: BugeyeConfig())
        XCTAssertFalse(Bugeye.isInstalled, "a refused build is not installed")
    }

    func testVersionIsTheBuildVersion() {
        XCTAssertEqual(Bugeye.version, "0.1.0")
    }
}
