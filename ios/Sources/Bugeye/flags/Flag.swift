import Foundation

/// A switch the tester can flip, registered with `Bugeye.registerFlags`.
public struct Flag: Identifiable, Equatable, Sendable {
    public var key: String
    public var title: String
    public var summary: String
    /// Shown under the toggle. iOS only.
    public var appliesWhen: String?
    public var defaultEnabled: Bool

    public var id: String { key }

    public init(
        key: String, title: String, summary: String = "", defaultEnabled: Bool = false, appliesWhen: String? = nil
    ) {
        self.key = key
        self.title = title
        self.summary = summary
        self.appliesWhen = appliesWhen
        self.defaultEnabled = defaultEnabled
    }
}
