import SwiftUI

/// Settings the host app can change before or after `Bugeye.install()`.
/// Most hosts only need the facade on `Bugeye`; this type holds the storage behind it.
public final class BugeyeConfig {
    public static let shared = BugeyeConfig()

    /// Colours used by every screen. Default: dark surfaces with a teal accent.
    public var palette: Palette = .dark

    /// Short label on the floating bubble and the home screen header.
    public var badgeText = "DEV"

    /// Launch argument that opens the tools automatically once the first scene is active.
    public var autoOpenArgument = "-bugeyeOpen"

    /// Type of the Home Screen quick action registered by `Bugeye.install()`.
    public var quickActionType = "dev.bugeye.open"

    /// Hosts offered by the connectivity probe. Empty: only custom hosts can be probed.
    public var probeHosts: [String] = []

    /// Links offered by the Links screen.
    public var links: [DevLink] = []

    /// Whether `install()` shows the floating bubble. Shake and the quick action work either way.
    public var showsFloatingBubble = true

    private init() {}
}
