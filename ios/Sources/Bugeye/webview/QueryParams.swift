import SwiftUI

enum QueryParams {
    /// Raw `key=value` pairs, NOT decoded, so a value reads exactly as sent.
    static func parameters(in url: String) -> [(key: String, value: String)] {
        guard let start = url.firstIndex(of: "?") else { return [] }
        var query = url[url.index(after: start)...]
        if let hash = query.firstIndex(of: "#") { query = query[..<hash] }
        return query.split(separator: "&").map { pair in
            let parts = pair.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)
            return (String(parts[0]), parts.count > 1 ? String(parts[1]) : "")
        }
    }
}
