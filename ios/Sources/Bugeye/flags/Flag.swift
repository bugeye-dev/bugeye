import Foundation

/// A switch the host app registers with `Bugeye.registerFlags(_:)`.
public struct Flag: Identifiable, Equatable {
    public var key: String
    public var title: String
    public var summary: String
    /// When a change takes effect, e.g. "Relaunch to apply it." Shown under the toggle.
    public var appliesWhen: String?
    public var defaultValue: Bool

    public var id: String { key }

    public init(key: String, title: String, summary: String = "", appliesWhen: String? = nil, defaultValue: Bool = false) {
        self.key = key
        self.title = title
        self.summary = summary
        self.appliesWhen = appliesWhen
        self.defaultValue = defaultValue
    }
}
