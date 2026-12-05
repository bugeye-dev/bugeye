import SwiftUI
import UIKit
import WebKit

/// In-app developer tools. Call `install` once at launch, in debug builds only.
///
/// Only `install`, `open`, `close` and `handleQuickAction` are `@MainActor`; the rest is thread-safe.
public enum Bugeye {

    /// The version of this build, written into every exported session.
    public static let version = "0.1.0"

    /// True once `install` has started Bugeye, false before it and in a build that refused to run.
    public static var isInstalled: Bool { BugeyeHub.isInstalled }

    // MARK: - Lifecycle

    /// Starts the capture sources and entry points; does nothing in App Store builds.
    ///
    /// Set `allowsAppStoreBuilds` on the config to run in one anyway.
    @MainActor
    public static func install(_ config: BugeyeConfig = .init()) {
        BugeyeHub.install(config: config)
    }

    /// Installs with a default config you edit in place: `Bugeye.install { $0.badgeText = "QA" }`.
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

    /// Opens the tools for Bugeye's Home Screen quick action; returns false for any other item.
    @MainActor @discardableResult
    public static func handleQuickAction(_ item: UIApplicationShortcutItem) -> Bool {
        guard BugeyeHub.isAllowedInThisBuild else { return false }
        return QuickActionTrigger.handle(item)
    }

    // MARK: - Network

    /// Captures traffic of sessions made from `configuration`; `URLSession.shared` needs no call.
    ///
    /// Call it before the session is created: an existing session's protocol list cannot change.
    public static func attach(to configuration: URLSessionConfiguration) {
        guard BugeyeHub.isAllowedInThisBuild else { return }
        var classes = configuration.protocolClasses ?? []
        guard !classes.contains(where: { $0 == NetworkCapture.self }) else { return }
        classes.insert(NetworkCapture.self, at: 0)
        configuration.protocolClasses = classes
    }

    // MARK: - Events

    /// Records an event; a `source` other than `app` also lists it under Live events.
    ///
    /// Values keep their JSON type. Containers nest four levels deep, deeper ones become JSON text.
    public static func logEvent(_ name: String,
                                properties: [String: Any] = [:],
                                category: String? = nil,
                                source: String = "app",
                                meta: [String: Any] = [:],
                                deliveries: [EventDelivery] = []) {
        guard BugeyeHub.isAllowedInThisBuild else { return }
        let entry = EventEntry(name: name, category: category, source: source, timestamp: Date(),
                               properties: EventValue.properties(from: properties),
                               meta: EventValue.properties(from: meta), deliveries: deliveries)
        if entry.isFromApp { EventLog.shared.insert(entry) } else { SdkEventLog.shared.insert(entry) }
    }

    /// Reports the properties the host merges onto every event.
    public static func setGlobalProperties(_ properties: [String: Any]) {
        guard BugeyeHub.isAllowedInThisBuild else { return }
        GlobalProperties.shared.set(EventValue.properties(from: properties))
    }

    // MARK: - Links

    /// Replaces the links on the Links screen; call it again whenever they change.
    public static func setLinks(_ links: [DevLink]) {
        guard BugeyeHub.isAllowedInThisBuild else { return }
        LinkBook.links = links
    }

    // MARK: - Errors and breadcrumbs

    /// Records an error the app handled.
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
        CrashLog.shared.record(CrashEntry(kind: .handledError, type: type, message: message,
                                          stackTrace: stackTrace, threadName: CrashLog.currentThreadName,
                                          timestamp: Date(),
                                          details: outcome == .reported ? [:] : ["outcome": outcome.rawValue]))
    }

    /// Adds a breadcrumb to the crash log.
    public static func leaveBreadcrumb(_ message: String) {
        guard BugeyeHub.isAllowedInThisBuild else { return }
        CrashLog.shared.breadcrumb(message)
    }

    // MARK: - Flags

    /// Registers flags the tester can switch on this device; a repeated key replaces the old flag.
    public static func registerFlags(_ flags: [Flag]) {
        guard BugeyeHub.isAllowedInThisBuild else { return BugeyeHub.registerRefusedDefaults(flags) }
        FlagBoard.shared.register(flags)
    }

    /// The flag's current value, or its default until the tester changes it.
    ///
    /// May block up to about a second right after launch while saved overrides load.
    public static func isEnabled(_ key: String) -> Bool {
        guard BugeyeHub.isAllowedInThisBuild else { return BugeyeHub.refusedDefault(for: key) }
        return FlagBoard.shared.isEnabled(key)
    }

    /// Calls `listener` on the main queue after each toggle; keep the result for as long as you listen.
    public static func addFlagsListener(_ listener: @escaping () -> Void) -> FlagsObservation {
        guard BugeyeHub.isAllowedInThisBuild else { return FlagsObservation { } }
        return FlagBoard.shared.addListener(listener)
    }

    /// Sets a flag from code.
    public static func setFlag(_ key: String, enabled: Bool) {
        guard BugeyeHub.isAllowedInThisBuild else { return }
        FlagBoard.shared.set(key, enabled: enabled)
    }

    // MARK: - Launch timing

    /// Reports that the first screen's content is drawn; recorded once per launch.
    public static func markFullyDrawn() {
        guard BugeyeHub.isAllowedInThisBuild else { return }
        LaunchTimer.markFullyDrawn(.fullyDrawn)
    }
}
