import Foundation

/// A switch the host app registers with `Bugeye.registerFlags(_:)`.
public struct Flag: Identifiable, Equatable, Sendable {
    public var key: String
    public var title: String
    public var summary: String
    /// When a change takes effect, e.g. "Relaunch to apply it." Shown under the toggle.
    public var appliesWhen: String?
    /// The state until the tester changes it, and what `isEnabled` returns in a build that refuses to run.
    public var defaultEnabled: Bool

    public var id: String { key }

    public init(key: String, title: String, summary: String = "", defaultEnabled: Bool = false, appliesWhen: String? = nil) {
        self.key = key
        self.title = title
        self.summary = summary
        self.appliesWhen = appliesWhen
        self.defaultEnabled = defaultEnabled
    }
}
