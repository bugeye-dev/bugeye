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

    /// Call as early as possible, before the first network request is made.
    static func install() {
        guard !installed else { return }
        installed = true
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
