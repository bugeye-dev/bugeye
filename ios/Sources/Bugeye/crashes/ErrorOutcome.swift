import Foundation

/// What became of an error.
public enum ErrorOutcome: String, Sendable {
    /// Swallowed by the app's own handler.
    case suppressed
    /// Reported explicitly rather than thrown.
    case reported
}
