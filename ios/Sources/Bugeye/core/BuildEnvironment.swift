import Foundation

/// What the running build looks like from the inside. Injectable so the release guard can be
/// tested without real provisioning files.
struct BuildEnvironment: Equatable {
    var isSimulator: Bool
    /// The main bundle carries `embedded.mobileprovision` (Debug, Ad Hoc, Enterprise/in-house
    /// builds, and TestFlight builds on some toolchains; never App Store downloads).
    var hasEmbeddedProvisioningProfile: Bool
    /// File name of the App Store receipt, if any. `sandboxReceipt` means TestFlight.
    var receiptFileName: String?

    var isTestFlight: Bool { receiptFileName == "sandboxReceipt" }

    /// The running environment.
    static var current: BuildEnvironment {
        #if targetEnvironment(simulator)
        let simulator = true
        #else
        let simulator = false
        #endif
        return BuildEnvironment(
            isSimulator: simulator,
            hasEmbeddedProvisioningProfile: Bundle.main.path(forResource: "embedded", ofType: "mobileprovision") != nil,
            receiptFileName: receiptURLFileName()
        )
    }

    // `appStoreReceiptURL` is deprecated from iOS 18 but has no synchronous replacement
    // (`AppTransaction` is async and needs a network round trip), and the file name is all we read.
    @available(iOS, deprecated: 18.0)
    private static func receiptURLFileName() -> String? {
        Bundle.main.appStoreReceiptURL?.lastPathComponent
    }
}

/// Decides whether Bugeye may start in a given build.
enum ReleaseGuard {
    /// True for the simulator, builds signed with a provisioning profile (Debug, Ad Hoc,
    /// Enterprise) and TestFlight. False for App Store builds unless `allowsAppStoreBuilds` is set.
    static func allowsInstall(in environment: BuildEnvironment, allowsAppStoreBuilds: Bool) -> Bool {
        if allowsAppStoreBuilds { return true }
        return environment.isSimulator
            || environment.hasEmbeddedProvisioningProfile
            || environment.isTestFlight
    }
}
