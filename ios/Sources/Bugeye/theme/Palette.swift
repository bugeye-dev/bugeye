import SwiftUI

/// The colours every Bugeye screen draws with. Override `Bugeye.palette` (or just
/// `Bugeye.accent`) from the host app to restyle the tools.
public struct Palette {
    public var background: Color
    public var surface: Color
    public var surfaceRaised: Color
    public var textPrimary: Color
    public var textSecondary: Color
    public var textMuted: Color
    public var success: Color
    public var warning: Color
    public var error: Color
    public var accent: Color

    public init(background: Color, surface: Color, surfaceRaised: Color,
                textPrimary: Color, textSecondary: Color, textMuted: Color,
                success: Color, warning: Color, error: Color, accent: Color) {
        self.background = background
        self.surface = surface
        self.surfaceRaised = surfaceRaised
        self.textPrimary = textPrimary
        self.textSecondary = textSecondary
        self.textMuted = textMuted
        self.success = success
        self.warning = warning
        self.error = error
        self.accent = accent
    }

    /// Default accent: teal #2DD4BF.
    public static let defaultAccent = Color(red: 45 / 255, green: 212 / 255, blue: 191 / 255)

    public static let dark = Palette(
        background: Color(red: 0.07, green: 0.07, blue: 0.09),
        surface: Color(red: 0.13, green: 0.13, blue: 0.16),
        surfaceRaised: Color(red: 0.19, green: 0.19, blue: 0.23),
        textPrimary: .white,
        textSecondary: Color(white: 0.65),
        textMuted: Color(white: 0.45),
        success: Color(red: 0.42, green: 0.85, blue: 0.55),
        warning: Color(red: 0.91, green: 0.77, blue: 0.41),
        error: Color(red: 0.91, green: 0.48, blue: 0.48),
        accent: defaultAccent
    )
}
