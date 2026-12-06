import Foundation

/// "418 ms" under a second, "1.21 s" from a second up. Shared by every screen that shows a time.
func formatDuration(ms: Int) -> String {
    ms < 1_000 ? "\(ms) ms" : String(format: "%.2f s", Double(ms) / 1_000)
}

/// "119 B", "1.5 KB", "2.0 MB": the same sizes on both platforms.
func formatSize(_ bytes: Int) -> String {
    switch bytes {
    case ..<1_024: return "\(bytes) B"
    case ..<1_048_576: return String(format: "%.1f KB", Double(bytes) / 1_024)
    default: return String(format: "%.1f MB", Double(bytes) / 1_048_576)
    }
}
