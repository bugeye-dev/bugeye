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
        // Earlier tests' writes can still be queued, and their notices would land on this listener.
        settle()
        var calls = 0
        let observation = Bugeye.addFlagsListener { _ in calls += 1 }
        Bugeye.setFlag(key, enabled: true)
        settle()
        XCTAssertEqual(calls, 1)
        observation.cancel()
        Bugeye.setFlag(key, enabled: false)
        settle()
        XCTAssertEqual(calls, 1, "cancelled")
    }

    func testListenerGetsTheEnabledKeysOnTheMainThreadFromABackgroundSetFlag() {
        let on = "on-\(UUID().uuidString)"
        let off = "off-\(UUID().uuidString)"
        Bugeye.registerFlags([Flag(key: on, title: "On", defaultEnabled: true), Flag(key: off, title: "Off")])
        settle()
        let heard = expectation(description: "listener")
        heard.assertForOverFulfill = false
        var keys: Set<String> = []
        var onMain = false
        let observation = Bugeye.addFlagsListener { enabled in
            onMain = Thread.isMainThread
            keys = enabled
            heard.fulfill()
        }
        DispatchQueue.global().async { Bugeye.setFlag(off, enabled: true) }
        wait(for: [heard], timeout: 30)
        XCTAssertTrue(onMain)
        XCTAssertTrue(keys.isSuperset(of: [on, off]))
        observation.cancel()
        settle()
    }

    func testDroppingTheObservationCancelsIt() {
        let key = "dropped-\(UUID().uuidString)"
        var calls = 0
        var observation: FlagsObservation? = Bugeye.addFlagsListener { _ in calls += 1 }
        XCTAssertNotNil(observation)
        observation = nil
        Bugeye.setFlag(key, enabled: true)
        settle()
        XCTAssertEqual(calls, 0)
    }

    func testCancelTwiceIsHarmless() {
        let observation = Bugeye.addFlagsListener { _ in }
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
        XCTAssertEqual(Bugeye.version, "0.1.0-alpha05")
    }
}
