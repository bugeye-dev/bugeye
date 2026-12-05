import Foundation

struct BuildEnvironment: Equatable {
    var isSimulator: Bool
    var hasEmbeddedProvisioningProfile: Bool
    // `sandboxReceipt` means TestFlight, which must stay allowed.
    var receiptFileName: String?

    var isTestFlight: Bool { receiptFileName == "sandboxReceipt" }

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

    // Deprecated in iOS 18, but TestFlight strips the profile too, so only the receipt tells them apart.
    @available(iOS, deprecated: 18.0)
    private static func receiptURLFileName() -> String? {
        Bundle.main.appStoreReceiptURL?.lastPathComponent
    }
}

enum ReleaseGuard {
    static func allowsInstall(in environment: BuildEnvironment, allowsAppStoreBuilds: Bool) -> Bool {
        if allowsAppStoreBuilds { return true }
        return environment.isSimulator
            || environment.hasEmbeddedProvisioningProfile
            || environment.isTestFlight
    }
}
