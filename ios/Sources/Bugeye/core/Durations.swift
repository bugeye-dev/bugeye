import Foundation

/// "418 ms" under a second, "1.21 s" from a second up. Shared by every screen that shows a time.
func formatDuration(ms: Int) -> String {
    ms < 1_000 ? "\(ms) ms" : String(format: "%.2f s", Double(ms) / 1_000)
}
