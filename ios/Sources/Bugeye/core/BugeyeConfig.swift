import SwiftUI

/// Settings for `Bugeye.install`, read once at install time.
public struct BugeyeConfig: Sendable {
    /// Accent colour of the tools; default teal.
    public var accent: Color = Palette.defaultAccent

    /// Short label on the bubble and in the header.
    public var badgeText = "DEV"

    /// Shows the floating bubble; shake and the quick action work either way.
    public var showBubble = true

    /// Opens the tools on shake.
    public var openOnShake = true

    /// Links shown on the Links screen.
    public var links: [DevLink] = []

    /// Hosts the connectivity probe offers.
    public var probeHosts: [String] = []

    /// Lets Bugeye start in an App Store build; ships the tools to users, so leave it off. iOS only.
    public var allowsAppStoreBuilds = false

    /// Launch argument that opens the tools at startup. iOS only.
    public var autoOpenArgument = "-bugeyeOpen"

    /// Type of the Home Screen quick action. iOS only.
    public var quickActionType = "dev.bugeye.open"

    public init() {}
}
