import SwiftUI

/// Settings for `Bugeye.install`, read once at install time.
public struct BugeyeConfig: Sendable {
    /// Accent colour of the tools. If you never set it, Bugeye follows your app's accent colour
    /// (`AccentColor` in the asset catalog, else the window tint), then cyan. SwiftUI-only `.tint` is not
    /// visible to it: set this instead.
    public var accent: Color {
        get { accentOverride ?? BugeyeTheme.defaultAccent }
        set { accentOverride = newValue }
    }

    var accentOverride: Color?

    /// Short label under the bubble's icon and on the quick action, such as a build variant. None by default.
    public var badgeText: String?

    /// Shows the floating bubble; shake and the quick action work either way.
    public var showBubble = true

    /// Opens the tools on shake.
    public var openOnShake = true

    /// Light or dark; light by default. `.auto` follows the app's window style, Info.plist, then the system.
    public var appearance: BugeyeAppearance = .light

    /// Hosts the connectivity probe offers.
    public var probeHosts: [String] = []

    /// `UserDefaults` suites the Preferences tool lists next to the app's own defaults. iOS only.
    public var preferenceSuites: [String] = []

    /// Lets Bugeye start in an App Store build, shipping the tools to users. Leave off. iOS only.
    public var allowsAppStoreBuilds = false

    /// Launch argument that opens the tools at startup. iOS only.
    public var autoOpenArgument = "-bugeyeOpen"

    /// Starts the AI bridge at launch until the tester changes it in Bugeye's Settings. Off by default.
    public var aiBridge = false

    /// Adds an "Open Bugeye" Home Screen quick action; pass its taps to `Bugeye.handleQuickAction`. Off removes it.
    public var addQuickAction = true

    /// Type of the Home Screen quick action. iOS only.
    public var quickActionType = "dev.bugeye.open"

    public init() {}
}
