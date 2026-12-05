import WebKit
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

    func testTheWholeMatrixOnADevice() {
        let receipts: [String?] = [nil, "receipt", "sandboxReceipt"]
        for profile in [false, true] {
            for receipt in receipts {
                let isAppStore = !profile && receipt != "sandboxReceipt"
                let environment = env(profile: profile, receipt: receipt)
                XCTAssertEqual(allowed(environment), !isAppStore, "profile \(profile), receipt \(receipt ?? "nil")")
                XCTAssertTrue(allowed(environment, override: true))
            }
        }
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
        Bugeye.install {
            $0.allowsAppStoreBuilds = true; $0.badgeText = "QA"
        }
        XCTAssertTrue(BugeyeHub.isInstalled, "the passed config overrides the guard")
        XCTAssertTrue(BugeyeHub.isAllowedInThisBuild)
        XCTAssertEqual(BugeyeHub.config.badgeText, "QA")
    }

    func testRefusedInstallDoesNotStart() {
        XCTAssertFalse(BugeyeHub.install(environment: env(receipt: "receipt")))
        XCTAssertFalse(BugeyeHub.isInstalled)
    }

    @MainActor
    func testRefusedBuildAddsNoWebScriptOrHandlerAndStartsNoVisit() {
        BugeyeHub.environmentProvider = { self.env(receipt: "receipt") }
        let fileURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("bugeye-guard-\(UUID().uuidString).json")
        defer { try? FileManager.default.removeItem(at: fileURL) }
        let store = WebTrail(fileURL: fileURL)
        let controller = WKUserContentController()

        let tracker = WebViewTracker.attach(to: controller, store: store)
        tracker.started(url: URL(string: "https://a.test/")!, authToken: "jwt")
        settle()
        store.flush()
        settle()

        XCTAssertTrue(controller.userScripts.isEmpty)
        // A duplicate name raises, so adding it ourselves proves attach registered nothing.
        controller.add(tracker, name: WebViewTracker.messageName)
        controller.removeScriptMessageHandler(forName: WebViewTracker.messageName)
        XCTAssertTrue(store.sessions.isEmpty)
        XCTAssertFalse(FileManager.default.fileExists(atPath: fileURL.path))
    }
}
