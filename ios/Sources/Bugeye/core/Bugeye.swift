import SwiftUI
import UIKit
import WebKit

/// Public entry point of the in-app developer tools.
///
/// Link the package in debug builds only, then:
/// ```swift
/// Bugeye.install { $0.badgeText = "QA" }             // as early as possible at launch
/// Bugeye.attach(to: configuration)                   // for each custom URLSessionConfiguration
/// ```
/// Nothing runs until `install()` is called, and `install()` refuses to start in App Store builds
/// (see ``BugeyeConfig/allowsAppStoreBuilds``). In such a build every method below is a no-op that
/// touches no store and no file; ``isEnabled(_:)`` answers the registered default.
///
/// Only `install`, `open`, `close` and `handleQuickAction` are `@MainActor`; every other method is safe from any thread.
public enum Bugeye {

    /// The version of this build of Bugeye. Written into every exported session.
    public static let version = "0.1.0"

    // MARK: - Lifecycle

    /// Starts every capture source and registers the entry points (floating bubble, shake,
    /// Home Screen quick action). Call it as early as possible at launch.
    ///
    /// Network capture: only `URLSession.shared` is captured automatically. A session you create
    /// yourself (including one an HTTP library such as Alamofire creates) is captured only if its
    /// configuration went through ``attach(to:)`` before the session was created, e.g.
    /// `Session(configuration: configuration)`.
    ///
    /// Does nothing, after logging one line, in App Store builds. Debug, Ad Hoc, Enterprise and
    /// TestFlight builds and the simulator are unaffected. Pass a config with
    /// ``BugeyeConfig/allowsAppStoreBuilds`` set to `true` to override. Apps with
    /// or without `UIScene` are both supported.
    @MainActor
    public static func install(_ config: BugeyeConfig = .init()) {
        BugeyeHub.install(config: config)
    }

    /// `install(_:)` with a closure that edits a default config:
    /// `Bugeye.install { $0.badgeText = "QA" }`.
    @MainActor
    public static func install(_ configure: (inout BugeyeConfig) -> Void) {
        var config = BugeyeConfig()
        configure(&config)
        install(config)
    }

    /// Shows the tools above the app. Does nothing unless Bugeye is installed.
    @MainActor
    public static func open() {
        guard BugeyeHub.isInstalled else { return }
        OverlayPresenter.shared.show()
    }

    /// Hides the tools.
    @MainActor
    public static func close() {
        guard BugeyeHub.isAllowedInThisBuild else { return }
        OverlayPresenter.shared.hide()
    }

    /// Handles a Home Screen quick action. Call it from `application(_:performActionFor:)`
    /// (or the scene delegate's equivalent). Returns true when the tools were opened; false for
    /// other actions and when Bugeye is not installed.
    @MainActor @discardableResult
    public static func handleQuickAction(_ item: UIApplicationShortcutItem) -> Bool {
        guard BugeyeHub.isAllowedInThisBuild else { return false }
        return QuickActionTrigger.handle(item)
    }

    // MARK: - Network

    /// Routes a session configuration's traffic through the capture. `URLSession.shared` is
    /// captured by `install()` alone; every other session needs this call on its configuration
    /// before the session is created (the protocol list of an existing session cannot be changed),
    /// for example the configuration you pass to Alamofire's `Session(configuration:)`.
    /// Does nothing in builds where `install()` refuses to start.
    public static func attach(to configuration: URLSessionConfiguration) {
        guard BugeyeHub.isAllowedInThisBuild else { return }
        var classes = configuration.protocolClasses ?? []
        guard !classes.contains(where: { $0 == NetworkCapture.self }) else { return }
        classes.insert(NetworkCapture.self, at: 0)
        configuration.protocolClasses = classes
    }

    // MARK: - Events

    /// Records an analytics-style event in Logs → Events.
    public static func logEvent(_ name: String,
                                properties: [String: Any] = [:],
                                kind: String = "event",
                                deliveries: [EventDelivery] = []) {
        guard BugeyeHub.isAllowedInThisBuild else { return }
        EventLog.shared.insert(EventEntry(name: name, kind: kind, timestamp: Date(),
                                          properties: EventValue.properties(from: properties),
                                          deliveries: deliveries))
    }

    /// Reports the properties the host merges onto every event. Shown under Logs → Global properties.
    public static func setGlobalProperties(_ properties: [String: Any]) {
        guard BugeyeHub.isAllowedInThisBuild else { return }
        GlobalProperties.shared.set(EventValue.properties(from: properties))
    }

    /// Records an event as an analytics SDK queued it, in Live events. `properties` are grouped
    /// by section title, e.g. `["Event properties": [...], "Super properties": [...]]`.
    public static func logSdkEvent(sdk: String,
                                   name: String,
                                   properties: [String: [String: Any]] = [:],
                                   distinctId: String? = nil,
                                   uuid: String? = nil,
                                   isAutomatic: Bool = false) {
        guard BugeyeHub.isAllowedInThisBuild else { return }
        var flat: [SdkEvent.Property] = []
        var remaining = FieldCap.propertyMap
        for group in properties.keys.sorted() {
            for (key, value) in (properties[group] ?? [:]).sorted(by: { $0.key < $1.key }) {
                // The whole map of one event stays within 64 KiB.
                guard remaining > key.utf8.count else { continue }
                let text = FieldCap.truncate("\(value)", toBytes: remaining - key.utf8.count)
                remaining -= key.utf8.count + text.utf8.count
                flat.append(.init(key: key, value: text, group: group))
            }
        }
        SdkEventLog.shared.insert(SdkEvent(sdk: sdk, name: name, timestamp: Date(), distinctId: distinctId,
                                           uuid: uuid, isAutomatic: isAutomatic, properties: flat))
    }

    // MARK: - Crashes and logs

    /// Records an error in Logs → Crashes. `outcome` says what became of the app.
    public static func logError(_ error: Error, outcome: ErrorOutcome = .reported, message: String? = nil) {
        guard BugeyeHub.isAllowedInThisBuild else { return }
        let nsError = error as NSError
        record(type: "\(type(of: error))", message: message ?? nsError.localizedDescription,
               stackTrace: Thread.callStackSymbols.joined(separator: "\n"), outcome: outcome)
    }

    /// Records an error described by plain strings.
    public static func logError(type: String, message: String?, stackTrace: String? = nil,
                                outcome: ErrorOutcome = .reported) {
        guard BugeyeHub.isAllowedInThisBuild else { return }
        record(type: type, message: message, stackTrace: stackTrace, outcome: outcome)
    }

    private static func record(type: String, message: String?, stackTrace: String?, outcome: ErrorOutcome) {
        CrashLog.shared.record(CrashEntry(kind: outcome.crashKind, type: type, message: message,
                                          stackTrace: stackTrace, threadName: CrashLog.currentThreadName,
                                          timestamp: Date(),
                                          details: outcome == .reported ? [:] : ["outcome": outcome.rawValue]),
                               synchronous: outcome == .fatal)
    }

    /// Adds a breadcrumb line to Logs → Crashes.
    public static func leaveBreadcrumb(_ message: String) {
        guard BugeyeHub.isAllowedInThisBuild else { return }
        CrashLog.shared.breadcrumb(message)
    }

    // MARK: - Flags

    /// Registers flags the tester can switch on this device. Registering a key again replaces it.
    public static func registerFlags(_ flags: [Flag]) {
        guard BugeyeHub.isAllowedInThisBuild else { return BugeyeHub.registerRefusedDefaults(flags) }
        FlagBoard.shared.register(flags)
    }

    /// Current value of a registered flag (the registered default until the tester changes it).
    ///
    /// Safe from any thread. It may block briefly (at most about a second) right after launch while
    /// the saved overrides load. In a build where Bugeye refuses to run it always returns the
    /// registered default and reads nothing from disk.
    public static func isEnabled(_ key: String) -> Bool {
        guard BugeyeHub.isAllowedInThisBuild else { return BugeyeHub.refusedDefault(for: key) }
        return FlagBoard.shared.isEnabled(key)
    }

    /// Sets a flag from code.
    public static func setFlag(_ key: String, enabled: Bool) {
        guard BugeyeHub.isAllowedInThisBuild else { return }
        FlagBoard.shared.set(key, enabled: enabled)
    }

    // MARK: - Launch timing

    /// Reports that a screen's real content is on screen. Records "time to fully drawn" once per launch.
    public static func markFullyDrawn() {
        guard BugeyeHub.isAllowedInThisBuild else { return }
        LaunchTimer.markFullyDrawn(.fullyDrawn)
    }
}
