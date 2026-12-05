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

    private static var installedFlag = false
    private static var installed: Bool {
        get { configLock.lock(); defer { configLock.unlock() }; return installedFlag }
        set { configLock.lock(); installedFlag = newValue; configLock.unlock() }
    }

    private static let configLock = NSLock()
    private static var currentConfig = BugeyeConfig()

    /// The config `install` was given (the defaults before that). Reads work from any thread.
    static var config: BugeyeConfig {
        get { configLock.lock(); defer { configLock.unlock() }; return currentConfig }
        set { configLock.lock(); currentConfig = newValue; configLock.unlock() }
    }

    /// True once `install()` has actually started Bugeye (not when it was refused).
    static var isInstalled: Bool { installed }

    /// Where the build environment comes from. Tests replace it to simulate a refused build.
    static var environmentProvider: () -> BuildEnvironment = { .current }

    private static let environmentLock = NSLock()
    private static var cachedEnvironment: BuildEnvironment?

    /// The build environment, read once (it looks at the bundle on disk).
    private static var environment: BuildEnvironment {
        environmentLock.lock()
        defer { environmentLock.unlock() }
        if let cachedEnvironment { return cachedEnvironment }
        let current = environmentProvider()
        cachedEnvironment = current
        return current
    }

    /// Whether the release guard lets Bugeye run in this build. Every public `Bugeye` method checks
    /// this first. The environment is cached; `allowsAppStoreBuilds` is read from the current config each time.
    static var isAllowedInThisBuild: Bool {
        ReleaseGuard.allowsInstall(in: environment, allowsAppStoreBuilds: config.allowsAppStoreBuilds)
    }

    // MARK: - Flag defaults in a refused build

    private static let refusedLock = NSLock()
    private static var refusedDefaults: [String: Bool] = [:]

    /// In a refused build the flag store is never touched; the registered defaults are kept here.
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

    /// Back to a fresh process, as far as the hub is concerned. Tests only.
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

    /// Call as early as possible, before the first network request is made.
    static func install(config: BugeyeConfig) {
        guard !installed else { return }
        self.config = config
        install(environment: environment)
    }

    /// `install()` with an injectable build environment.
    /// - Returns: false when the release guard refused to start.
    @discardableResult
    static func install(environment: BuildEnvironment) -> Bool {
        guard !installed else { return true }
        guard ReleaseGuard.allowsInstall(in: environment,
                                         allowsAppStoreBuilds: config.allowsAppStoreBuilds) else {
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
        NSLog("Bugeye: not starting in an App Store build. Pass a BugeyeConfig with allowsAppStoreBuilds = true to Bugeye.install to override.")
    }

    private static func startEverything() {
        // Flags and mock rules are read on the launch path (feature checks, the first requests),
        // so their loads go first on the I/O queue, ahead of larger stores and migrations.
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
