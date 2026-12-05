import SwiftUI
import UIKit

/// Internal controller: wires every capture source and entry point together.
enum BugeyeHub {
    /// Passed by UI tests so the rules they save stay out of normal use.
    static let uiTestArgument = "-bugeyeUITest"
    static var isUITestRun: Bool { ProcessInfo.processInfo.arguments.contains(uiTestArgument) }

    /// True inside a unit-test host app (not for UI tests, which launch the app normally).
    static var isUnitTestHost: Bool {
        ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] != nil
    }

    private static var installed = false

    /// True once `install()` has actually started Bugeye (not when it was refused).
    static var isInstalled: Bool { installed }

    /// Whether the release guard lets Bugeye run in this build.
    static var isAllowedInThisBuild: Bool {
        ReleaseGuard.allowsInstall(in: .current, allowsAppStoreBuilds: BugeyeConfig.shared.allowsAppStoreBuilds)
    }

    /// Call as early as possible, before the first network request is made.
    static func install() {
        install(environment: .current)
    }

    /// `install()` with an injectable build environment.
    /// - Returns: false when the release guard refused to start.
    @discardableResult
    static func install(environment: BuildEnvironment) -> Bool {
        guard !installed else { return true }
        guard ReleaseGuard.allowsInstall(in: environment,
                                         allowsAppStoreBuilds: BugeyeConfig.shared.allowsAppStoreBuilds) else {
            refuse()
            return false
        }
        installed = true
        startEverything()
        return true
    }

    private static var refused = false

    /// Release builds: say so once, and clear a quick action an earlier build registered.
    private static func refuse() {
        QuickActionTrigger.unregister()
        guard !refused else { return }
        refused = true
        NSLog("Bugeye: not starting in an App Store build. Set BugeyeConfig.shared.allowsAppStoreBuilds = true to override.")
    }

    private static func startEverything() {
        // Flags and mock rules are read on the launch path (feature checks, the first requests),
        // so their loads go first on the I/O queue, ahead of larger stores and migrations.
        _ = FlagBoard.shared
        _ = MockBook.shared
        let config = BugeyeConfig.shared
        MachStats.recordMainThread()
        LaunchTimer.install()
        URLProtocol.registerClass(NetworkCapture.self)
        ShakeTrigger.start()
        if config.showsFloatingBubble {
            OverlayPresenter.shared.showFloatingButtonOnFirstActiveScene()
        }
        // After launch, so a handler installed by a crash reporter is chained to rather than replaced.
        OverlayPresenter.shared.onFirstActiveScene { _ in CrashCapture.installUncaughtExceptionHandler() }
        // Performance. Kept out of the unit-test host: tests block the main thread on purpose, and
        // the test runner ends the process without a clean exit — both would land in the real log.
        _ = PerfMonitor.shared   // counts memory warnings from launch
        if !isUnitTestHost {
            ExitWatch.shared.start()
            // After launch, like Apple's own hang reporting: the main thread is legitimately busy
            // before the first scene is up, and every launch would otherwise log a "freeze".
            OverlayPresenter.shared.onFirstActiveScene { _ in HangWatcher.shared.start() }
        }
        PerfOverlay.shared.restoreOnFirstActiveScene()
        QuickActionTrigger.register()
        if ProcessInfo.processInfo.arguments.contains(config.autoOpenArgument) {
            OverlayPresenter.shared.openOnFirstActiveScene()
        }
    }
}
