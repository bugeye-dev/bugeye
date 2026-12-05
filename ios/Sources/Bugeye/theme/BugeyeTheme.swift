import SwiftUI

/// Colour lookups used by every screen. Values come from the active `Palette`.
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

    /// Highlights bursts of repeated calls.
    static let burst = Color(red: 0.91, green: 0.64, blue: 0.17)
    /// Marks calls and rules served by a mock.
    static let mockBadge = Color.purple
    /// Background of code editors.
    static let editorSurface = Color(red: 0.11, green: 0.11, blue: 0.14)

    static func statusColor(for exchange: HttpExchange) -> Color {
        if exchange.state == .inFlight { return .gray }
        guard let code = exchange.statusCode else { return .red }
        switch code {
        case 200...299: return .green
        case 300...399: return .yellow
        case 400...499: return .orange
        default: return .red
        }
    }
}
