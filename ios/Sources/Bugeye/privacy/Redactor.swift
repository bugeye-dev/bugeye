import Foundation

/// The single place that decides what counts as a secret, and how it is hidden.
///
/// Every function is pure. The default lists are shared, word for word, with the Android build.
enum Redactor {
    static let mask = "••••"

    /// Header names, compared case-insensitively and exactly.
    static let sensitiveHeaders: Set<String> = [
        "authorization", "proxy-authorization", "cookie", "set-cookie", "x-api-key", "x-auth-token"
    ]

    /// Fragments of query-parameter, JSON and localStorage keys, compared case-insensitively
    /// as substrings (`refresh_token` and `X-Session-Id` both match).
    static let sensitiveKeyFragments = [
        "token", "password", "passwd", "secret", "otp", "apikey", "api_key", "auth", "session", "cookie", "credential"
    ]

    static func isSensitiveHeader(_ name: String) -> Bool {
        sensitiveHeaders.contains(name.lowercased())
    }

    static func isSensitiveKey(_ key: String) -> Bool {
        let lowered = key.lowercased()
        return sensitiveKeyFragments.contains { lowered.contains($0) }
    }

    /// Same headers, with the value of every sensitive one replaced by the mask.
    static func maskHeaders(_ headers: [String: String]) -> [String: String] {
        headers.reduce(into: [:]) { result, pair in
            result[pair.key] = isSensitiveHeader(pair.key) ? mask : pair.value
        }
    }

    /// Masks the values of sensitive query parameters, leaving every other character of the
    /// URL exactly as it was (no re-encoding, no reordering). A fragment is left alone.
    static func maskQuery(inURL url: String) -> String {
        guard let questionMark = url.firstIndex(of: "?") else { return url }
        let queryStart = url.index(after: questionMark)
        let queryEnd = url[queryStart...].firstIndex(of: "#") ?? url.endIndex
        let masked = url[queryStart..<queryEnd].split(separator: "&", omittingEmptySubsequences: false).map { pair -> String in
            guard let equals = pair.firstIndex(of: "=") else { return String(pair) }
            let name = String(pair[..<equals]).removingPercentEncoding ?? String(pair[..<equals])
            return isSensitiveKey(name) ? "\(pair[...equals])\(mask)" : String(pair)
        }
        return String(url[..<queryStart]) + masked.joined(separator: "&") + String(url[queryEnd...])
    }

    /// Masks the value of every sensitive key, at any depth, when `text` is a JSON object or array.
    /// Anything that does not parse as JSON is returned unchanged. Re-serialising may change
    /// whitespace and key order; that is the price of masking structurally.
    static func maskJSON(_ text: String) -> String {
        guard text.utf8.count <= NetworkCapture.bodyCap,
              let data = text.data(using: .utf8),
              let parsed = try? JSONSerialization.jsonObject(with: data),
              parsed is [String: Any] || parsed is [Any],
              let output = try? JSONSerialization.data(withJSONObject: maskValue(parsed),
                                                       options: [.sortedKeys, .withoutEscapingSlashes]),
              let result = String(data: output, encoding: .utf8) else { return text }
        return result
    }

    private static func maskValue(_ value: Any) -> Any {
        if let object = value as? [String: Any] {
            return object.reduce(into: [String: Any]()) { result, pair in
                result[pair.key] = isSensitiveKey(pair.key) ? mask : maskValue(pair.value)
            }
        }
        if let array = value as? [Any] { return array.map(maskValue) }
        return value
    }

    /// A localStorage value as it is written to disk: wholly masked for a sensitive key,
    /// otherwise masked inside when it is JSON.
    static func maskStorageValue(_ value: String?, forKey key: String?) -> String? {
        guard let value else { return nil }
        if let key, isSensitiveKey(key) { return mask }
        return maskJSON(value)
    }
}
