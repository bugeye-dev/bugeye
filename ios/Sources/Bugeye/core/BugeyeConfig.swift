import SwiftUI

/// Settings for ``Bugeye/install(_:)``. Build one, change what you need, and pass it in:
/// ```swift
/// Bugeye.install { $0.badgeText = "QA" }
/// ```
/// The value is read once, when Bugeye starts. Changing a copy afterwards has no effect.
public struct BugeyeConfig: Sendable {
    /// Accent colour for buttons, links and highlights. Default: teal #2DD4BF.
    public var accent: Color = Palette.defaultAccent

    /// Short label on the floating bubble and the home screen header.
    public var badgeText = "DEV"

    /// Whether `install` shows the floating bubble. Shake and the quick action work either way.
    public var showBubble = true

    /// Whether shaking the device opens the tools.
    public var openOnShake = true

    /// Links offered by the Links screen.
    public var links: [DevLink] = []

    /// Hosts offered by the connectivity probe. Empty: only custom hosts can be probed.
    public var probeHosts: [String] = []

    /// Whether Bugeye may start in an App Store build. Default `false`: `install` logs
    /// one line and does nothing when the app is neither running in the simulator, nor signed
    /// with a provisioning profile (Debug, Ad Hoc, Enterprise), nor a TestFlight build. Set it
    /// only for builds you really mean to ship with the tools. iOS only.
    public var allowsAppStoreBuilds = false

    /// Launch argument that opens the tools automatically once the first scene is active. iOS only.
    public var autoOpenArgument = "-bugeyeOpen"

    /// Type of the Home Screen quick action registered by `install`. iOS only.
    public var quickActionType = "dev.bugeye.open"

    public init() {}
}
