import SwiftUI
import UIKit

enum BugeyeHub {
    static let uiTestArgument = "-bugeyeUITest"
    static var isUITestRun: Bool { ProcessInfo.processInfo.arguments.contains(uiTestArgument) }

    static var isUnitTestHost: Bool {
        ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] != nil
    }

    private static var installedFlag = false
    private static var installed: Bool {
        get { configLock.lock(); defer { configLock.unlock() }; return installedFlag }
        set { configLock.lock(); installedFlag = newValue; configLock.unlock() }
    }

    private static let configLock = NSLock()
    private static var currentConfig = BugeyeConfig()

    static var config: BugeyeConfig {
        get { configLock.lock(); defer { configLock.unlock() }; return currentConfig }
        set { configLock.lock(); currentConfig = newValue; configLock.unlock() }
    }

    static var isInstalled: Bool { installed }

    static var environmentProvider: () -> BuildEnvironment = { .current }

    private static let environmentLock = NSLock()
    private static var cachedEnvironment: BuildEnvironment?

    private static var environment: BuildEnvironment {
        environmentLock.lock()
        defer { environmentLock.unlock() }
        if let cachedEnvironment { return cachedEnvironment }
        let current = environmentProvider()
        cachedEnvironment = current
        return current
    }

    // The environment is cached; `allowsAppStoreBuilds` is read from the live config each call.
    static var isAllowedInThisBuild: Bool {
        ReleaseGuard.allowsInstall(in: environment, allowsAppStoreBuilds: config.allowsAppStoreBuilds)
    }

    private static let refusedLock = NSLock()
    private static var refusedDefaults: [String: Bool] = [:]

    static func registerRefusedDefaults(_ flags: [Flag]) {
        refusedLock.lock()
        defer { refusedLock.unlock() }
        for flag in flags { refusedDefaults[flag.key] = flag.defaultEnabled }
    }

    static func refusedDefault(for key: String) -> Bool {
        refusedLock.lock()
        defer { refusedLock.unlock() }
        return refusedDefaults[key] ?? false
    }

    static func resetForTesting() {
        installed = false
        refused = false
        config = BugeyeConfig()
        LinkBook.links = []
        environmentLock.lock()
        cachedEnvironment = nil
        environmentProvider = { .current }
        environmentLock.unlock()
        refusedLock.lock()
        refusedDefaults = [:]
        refusedLock.unlock()
        URLProtocol.unregisterClass(NetworkCapture.self)
    }

    static func install(config: BugeyeConfig) {
        guard !installed else { return }
        self.config = config
        install(environment: environment)
    }

    @discardableResult
    static func install(environment: BuildEnvironment) -> Bool {
        guard !installed else { return true }
        guard
            ReleaseGuard.allowsInstall(
                in: environment,
                allowsAppStoreBuilds: config.allowsAppStoreBuilds)
        else {
            refuse()
            return false
        }
        installed = true
        startEverything()
        return true
    }

    private static var refused = false

    // Also clears a quick action an earlier non-release build registered.
    private static func refuse() {
        QuickActionTrigger.unregister()
        guard !refused else { return }
        refused = true
        NSLog(
            "Bugeye: not starting in an App Store build. Pass a BugeyeConfig with allowsAppStoreBuilds = true to Bugeye.install to override."
        )
    }

    private static func startEverything() {
        // Flags and mock rules load first on the I/O queue; launch-path checks wait on them.
        _ = FlagBoard.shared
        _ = MockBook.shared
        let config = Self.config
        MachStats.recordMainThread()
        LaunchTimer.install()
        URLProtocol.registerClass(NetworkCapture.self)
        ShakeTrigger.start()
        if config.showBubble {
            OverlayPresenter.shared.showFloatingButtonOnFirstActiveScene()
        }
        // After launch, so a crash reporter's uncaught-exception handler is chained, not replaced.
        OverlayPresenter.shared.onFirstActiveScene { _ in CrashCapture.installUncaughtExceptionHandler() }
        // Not in the unit-test host: tests block main on purpose and the runner exits uncleanly.
        _ = PerfMonitor.shared
        if !isUnitTestHost {
            ExitWatch.shared.start()
            // After launch: main is busy until the first scene and would log a false freeze.
            OverlayPresenter.shared.onFirstActiveScene { _ in HangWatcher.shared.start() }
        }
        PerfOverlay.shared.restoreOnFirstActiveScene()
        AIBridge.shared.startIfEnabled(configDefault: config.aiBridge)
        if config.addQuickAction { QuickActionTrigger.register() } else { QuickActionTrigger.unregister() }
        if ProcessInfo.processInfo.arguments.contains(config.autoOpenArgument) {
            OverlayPresenter.shared.openOnFirstActiveScene()
        }
    }
}
