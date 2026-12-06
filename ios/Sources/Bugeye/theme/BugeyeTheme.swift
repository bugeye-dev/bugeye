import SwiftUI
import UIKit

enum BugeyeTheme {
    static var palette: Palette {
        var palette = Palette.dark
        palette.accent = Color(rgb: resolvedAccent.accent)
        palette.onAccent = Color(rgb: resolvedAccent.onAccent)
        return palette
    }

    private static var resolvedAccent = AccentResolver.resolve(config: nil, host: nil)

    /// Resolves the accent when the bubble or the tools are about to show. Main thread only.
    static func refreshAccent(keyWindow: UIWindow?, hostAccent: HostAccent = .live) {
        let configured = BugeyeHub.config.accentOverride.flatMap { HostAccent.rgb(of: UIColor($0)) }
        let host = configured == nil ? hostAccent.read(windowTint: keyWindow?.tintColor) : nil
        resolvedAccent = AccentResolver.resolve(config: configured, host: host)
    }

    static var background: Color { palette.background }
    static var surface: Color { palette.surface }
    static var surfaceRaised: Color { palette.surfaceRaised }
    static var accent: Color { palette.accent }
    static var onAccent: Color { palette.onAccent }
    static var textPrimary: Color { palette.textPrimary }
    static var textSecondary: Color { palette.textSecondary }
    static var textMuted: Color { palette.textMuted }
    static var success: Color { palette.success }
    static var warning: Color { palette.warning }
    static var error: Color { palette.error }

    static let burst = Color(red: 0.91, green: 0.64, blue: 0.17)
    static let mockBadge = Color.purple
    static let editorSurface = Color(red: 0.11, green: 0.11, blue: 0.14)

    static func statusColor(for exchange: HttpExchange) -> Color {
        switch exchange.statusTone {
        case .success: return success
        case .muted: return textSecondary
        case .warning: return warning
        case .error: return error
        }
    }
}

extension Color {
    init(rgb: UInt32) {
        self.init(
            red: Double((rgb >> 16) & 0xFF) / 255, green: Double((rgb >> 8) & 0xFF) / 255,
            blue: Double(rgb & 0xFF) / 255)
    }
}
