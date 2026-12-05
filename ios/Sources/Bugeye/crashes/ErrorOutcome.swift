import Foundation

/// What became of an error.
public enum ErrorOutcome: String, Sendable {
    case suppressed
    case reported
}
