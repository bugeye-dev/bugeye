import SwiftUI
import UIKit

/// Colour tokens. Light is the default; dark is the derived set and follows the resolved colour scheme.
enum BugeyeTheme {
    private static var resolvedAccent = AccentResolver.resolve(config: nil, host: nil)

    static let defaultAccent = Color(rgb: 0x22D3EE)

    /// Resolves the accent when the bubble or the tools are about to show. Main thread only.
    static func refreshAccent(keyWindow: UIWindow?, hostAccent: HostAccent = .live) {
        let configured = BugeyeHub.config.accentOverride.flatMap { HostAccent.rgb(of: UIColor($0)) }
        let host = configured == nil ? hostAccent.read(windowTint: keyWindow?.tintColor) : nil
        resolvedAccent = AccentResolver.resolve(config: configured, host: host)
    }

    // MARK: Accent

    /// A fill only: buttons, count badges, switch tracks. Text and strokes use `accentText`.
    static var accent: Color { Color(rgb: resolvedAccent.accent) }
    static var onAccent: Color { Color(rgb: resolvedAccent.onAccent) }
    static var accentPressed: Color { Color(rgb: AccentResolver.over(0x000000, resolvedAccent.accent, alpha: 0.12)) }

    static var accentText: Color {
        .dynamic(light: resolvedAccent.accentTextLight, dark: resolvedAccent.accentTextDark)
    }

    static var accentSubtle: Color {
        .dynamic(
            light: AccentResolver.over(resolvedAccent.accent, 0xFFFFFF, alpha: 0.14),
            dark: AccentResolver.over(resolvedAccent.accent, darkSurface, alpha: 0.22))
    }

    // MARK: Neutrals

    private static let darkSurface: UInt32 = 0x121214

    /// Dark is true black, with cards and wells a step up so they still separate.
    static let canvas = Color.dynamic(light: 0xFAF8F5, dark: 0x000000)
    static let surface = Color.dynamic(light: 0xFFFFFF, dark: darkSurface)
    static let subtle = Color.dynamic(light: 0xECE7F8, dark: 0x1C1C1F)
    static let hero = Color.dynamic(light: 0x01073C, dark: 0x1F1C33)
    static let border = Color.dynamic(light: 0xE8E5F2, dark: 0x2A2A2E)
    static let borderStrong = Color.dynamic(light: 0xA8A4BC, dark: 0x5A5A61)
    static let textPrimary = Color.dynamic(light: 0x01073C, dark: 0xF4F3F8)
    static let textSecondary = Color.dynamic(light: 0x6E6A88, dark: 0xA8A4BC)
    static let textTertiary = Color.dynamic(light: 0xA8A4BC, dark: 0x6E6A88)

    /// Ink pair for toasts, which sit above everything else.
    static let inverse = (
        fill: Color.dynamic(light: 0x01073C, dark: 0xF4F3F8), on: Color.dynamic(light: 0xFFFFFF, dark: 0x000000)
    )

    // MARK: Status

    static let success = Color(rgb: 0x5BB98B)
    static let successSubtle = Color.dynamic(light: 0xDDF6EC, dark: 0x2B3838)
    static let successText = Color.dynamic(light: 0x1E874B, dark: 0x7ED3A6)
    static let warning = Color(rgb: 0xFEBB10)
    static let warningSubtle = Color.dynamic(light: 0xFDE68A, dark: 0x3E362C)
    static let warningText = Color.dynamic(light: 0x77302F, dark: 0xF6CB5C)
    static let danger = Color.dynamic(light: 0xD92D20, dark: 0xF2554A)
    static let dangerSubtle = Color.dynamic(light: 0xFBEAE9, dark: 0x3F2C32)
    static let dangerText = Color.dynamic(light: 0xD92D20, dark: 0xFF8A7E)

    // MARK: Tones

    enum Tone {
        case violet, blue, amber, green, accent, danger, neutral

        var fill: Color {
            switch self {
            case .violet: return .dynamic(light: 0xF1E5FF, dark: 0x332F46)
            case .blue: return .dynamic(light: 0xC3D1F9, dark: 0x313445)
            case .amber: return .dynamic(light: 0xFDE68A, dark: 0x3E362C)
            case .green: return .dynamic(light: 0xDDF6EC, dark: 0x2B3838)
            case .accent: return BugeyeTheme.accentSubtle
            case .danger: return BugeyeTheme.dangerSubtle
            case .neutral: return BugeyeTheme.subtle
            }
        }

        var ink: Color {
            switch self {
            case .violet: return .dynamic(light: 0x4101F7, dark: 0xB4A0FF)
            case .blue: return .dynamic(light: 0x1E3A8A, dark: 0xA6BEF5)
            case .amber: return BugeyeTheme.warningText
            case .green: return BugeyeTheme.successText
            case .accent: return BugeyeTheme.accentText
            case .danger: return BugeyeTheme.dangerText
            case .neutral: return BugeyeTheme.textSecondary
            }
        }
    }

    // MARK: Code

    /// JSON syntax, fixed so it never follows the host accent. Each is 4.5:1 or more on `subtle`.
    static let codeKey = Color.dynamic(light: 0x5B21B6, dark: 0xC4B5FD)
    static let codeString = Color.dynamic(light: 0x9A3412, dark: 0xFDBA74)
    static let codeNumber = Color.dynamic(light: 0x047857, dark: 0x6EE7B7)
    static let codeLiteral = Color.dynamic(light: 0x1D4ED8, dark: 0x93C5FD)
    static let codePunctuation = Color.dynamic(light: 0x676480, dark: 0xA8A4BC)

    // MARK: Gradients

    /// Identity card: a wash of the accent over the surface.
    static func identityGradient(_ scheme: ColorScheme) -> LinearGradient {
        let accent = resolvedAccent.accent
        if scheme == .dark {
            return gradient([(AccentResolver.over(accent, darkSurface, alpha: 0.22), 0), (darkSurface, 1)])
        }
        return gradient([
            (AccentResolver.over(accent, 0xFFFFFF, alpha: 0.18), 0),
            (AccentResolver.over(accent, 0xFFFFFF, alpha: 0.12), 0.55), (0xFFFFFF, 1)
        ])
    }

    /// Any dark hero or featured block: `hero` toward the accent.
    static func heroGradient(_ scheme: ColorScheme) -> LinearGradient {
        let base: UInt32 = scheme == .dark ? 0x1F1C33 : 0x01073C
        return gradient([(base, 0), (AccentResolver.over(resolvedAccent.accent, base, alpha: 0.28), 1)])
    }

    private static func gradient(_ stops: [(UInt32, Double)]) -> LinearGradient {
        LinearGradient(
            stops: stops.map { .init(color: Color(rgb: $0.0), location: $0.1) },
            startPoint: .topLeading, endPoint: .bottomTrailing)
    }

    // MARK: Status of a call

    static func statusColor(for exchange: HttpExchange) -> Color {
        switch exchange.statusTone {
        case .success: return successText
        case .muted: return textSecondary
        case .warning, .error: return dangerText
        }
    }
}

extension Color {
    init(rgb: UInt32) {
        self.init(
            red: Double((rgb >> 16) & 0xFF) / 255, green: Double((rgb >> 8) & 0xFF) / 255,
            blue: Double(rgb & 0xFF) / 255)
    }

    /// Resolves per trait collection, so it follows whichever scheme the hosting window has.
    static func dynamic(light: UInt32, dark: UInt32) -> Color {
        Color(
            UIColor { traits in
                let rgb = traits.userInterfaceStyle == .dark ? dark : light
                return UIColor(
                    red: CGFloat((rgb >> 16) & 0xFF) / 255, green: CGFloat((rgb >> 8) & 0xFF) / 255,
                    blue: CGFloat(rgb & 0xFF) / 255, alpha: 1)
            })
    }
}
