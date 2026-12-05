import Foundation

/// What became of the app after an error. The names match Android's `Outcome`.
public enum ErrorOutcome: String, Sendable {
    /// The app's own handler swallowed it and kept running.
    case suppressed
    /// Reported explicitly rather than thrown. The default.
    case reported
}
