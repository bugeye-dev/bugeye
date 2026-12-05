import Foundation

/// A link the host app sets in `BugeyeConfig.links`. `url` is a full URL or a URL
/// scheme prefix such as "myapp://home".
public struct DevLink: Identifiable, Equatable, Sendable {
    public var title: String
    public var url: String
    public var id: String { title + url }

    public init(title: String, url: String) {
        self.title = title
        self.url = url
    }
}
