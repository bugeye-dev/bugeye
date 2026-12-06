import SwiftUI

enum BugeyeTheme {
    static var palette: Palette {
        var palette = Palette.dark
        palette.accent = BugeyeHub.config.accent
        return palette
    }

    static var background: Color { palette.background }
    static var surface: Color { palette.surface }
    static var surfaceRaised: Color { palette.surfaceRaised }
    static var accent: Color { palette.accent }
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
