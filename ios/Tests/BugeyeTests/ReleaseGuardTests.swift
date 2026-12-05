import XCTest
@testable import Bugeye

final class ReleaseGuardTests: XCTestCase {
    override func setUp() {
        super.setUp()
        BugeyeHub.resetForTesting()
    }

    override func tearDown() {
        BugeyeHub.resetForTesting()
        super.tearDown()
    }

    private func env(simulator: Bool = false, profile: Bool = false, receipt: String? = nil) -> BuildEnvironment {
        BuildEnvironment(isSimulator: simulator, hasEmbeddedProvisioningProfile: profile, receiptFileName: receipt)
    }

    private func allowed(_ environment: BuildEnvironment, override: Bool = false) -> Bool {
        ReleaseGuard.allowsInstall(in: environment, allowsAppStoreBuilds: override)
    }

    func testSimulatorIsAllowed() {
        XCTAssertTrue(allowed(env(simulator: true)))
    }

    func testDebugSignedDeviceBuildIsAllowed() {
        XCTAssertTrue(allowed(env(profile: true, receipt: nil)))
    }

    func testAdHocAndEnterpriseBuildsAreAllowed() {
        // Both carry a profile; neither has an App Store receipt.
        XCTAssertTrue(allowed(env(profile: true, receipt: nil)))
        XCTAssertTrue(allowed(env(profile: true, receipt: "receipt")))
    }

    func testTestFlightIsAllowedWithOrWithoutProfile() {
        XCTAssertTrue(allowed(env(receipt: "sandboxReceipt")))
        XCTAssertTrue(allowed(env(profile: true, receipt: "sandboxReceipt")))
    }

    func testAppStoreBuildIsRefused() {
        XCTAssertFalse(allowed(env(receipt: "receipt")))
        XCTAssertFalse(allowed(env(receipt: nil)))
    }

    func testOverrideAllowsAppStoreBuild() {
        XCTAssertTrue(allowed(env(receipt: "receipt"), override: true))
    }

    @MainActor
    func testTheInstalledConfigDecidesTheAppStoreGuard() {
        BugeyeHub.environmentProvider = { self.env(receipt: "receipt") }
        Bugeye.install(BugeyeConfig())
        XCTAssertFalse(BugeyeHub.isInstalled, "default config refuses an App Store build")
        XCTAssertFalse(BugeyeHub.isAllowedInThisBuild)
        BugeyeHub.resetForTesting()

        BugeyeHub.environmentProvider = { self.env(receipt: "receipt") }
        Bugeye.install { $0.allowsAppStoreBuilds = true; $0.badgeText = "QA" }
        XCTAssertTrue(BugeyeHub.isInstalled, "the passed config overrides the guard")
        XCTAssertTrue(BugeyeHub.isAllowedInThisBuild)
        XCTAssertEqual(BugeyeHub.config.badgeText, "QA")
    }

    func testRefusedInstallDoesNotStart() {
        XCTAssertFalse(BugeyeHub.install(environment: env(receipt: "receipt")))
        XCTAssertFalse(BugeyeHub.isInstalled)
    }
}
