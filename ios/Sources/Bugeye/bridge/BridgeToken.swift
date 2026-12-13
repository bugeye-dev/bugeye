import Foundation
import Security

/// The bearer token: 32 random bytes, base64url, kept in the Bugeye directory.
final class BridgeToken {
    private let fileURL: URL?
    private let lock = NSLock()
    private var cached: String?

    init(fileURL: URL?) { self.fileURL = fileURL }

    /// Made on first use, so it exists only once the bridge has been turned on.
    var value: String {
        lock.lock()
        defer { lock.unlock() }
        if let cached { return cached }
        if let saved = Self.read(fileURL) {
            cached = saved
            return saved
        }
        return renew()
    }

    @discardableResult
    func regenerate() -> String {
        lock.lock()
        defer { lock.unlock() }
        return renew()
    }

    /// Caller holds the lock.
    private func renew() -> String {
        let fresh = Self.generate()
        cached = fresh
        Self.write(fresh, to: fileURL)
        return fresh
    }

    func matches(_ candidate: String) -> Bool {
        Self.constantTimeEqual(Array(candidate.utf8), Array(value.utf8))
    }

    static func generate() -> String {
        var bytes = [UInt8](repeating: 0, count: 32)
        if SecRandomCopyBytes(kSecRandomDefault, bytes.count, &bytes) != errSecSuccess {
            for index in bytes.indices { bytes[index] = UInt8.random(in: 0...255) }
        }
        return Data(bytes).base64EncodedString()
            .replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }

    /// Visits every byte of the longer input, so the time does not say where a guess went wrong.
    static func constantTimeEqual(_ lhs: [UInt8], _ rhs: [UInt8]) -> Bool {
        var difference = lhs.count ^ rhs.count
        for index in 0..<max(lhs.count, rhs.count) {
            let left = index < lhs.count ? lhs[index] : 0
            let right = index < rhs.count ? rhs[index] : 0
            difference |= Int(left ^ right)
        }
        return difference == 0
    }

    private static func read(_ url: URL?) -> String? {
        guard let url, let text = try? String(contentsOf: url, encoding: .utf8) else { return nil }
        let token = text.trimmingCharacters(in: .whitespacesAndNewlines)
        return token.count == 43 ? token : nil
    }

    private static func write(_ token: String, to url: URL?) {
        guard let url else { return }
        let directory = url.deletingLastPathComponent()
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        try? Data(token.utf8).write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        var excluded = URLResourceValues()
        excluded.isExcludedFromBackup = true
        var target = url
        try? target.setResourceValues(excluded)
    }
}

/// Seconds on a clock that moves only forward, including while the phone sleeps. Changing the date cannot
/// extend an approval or free a client slot.
enum BridgeClock {
    static func now() -> TimeInterval {
        TimeInterval(clock_gettime_nsec_np(CLOCK_MONOTONIC_RAW)) / 1_000_000_000
    }
}

/// One approval covers every write until the app restarts, the bridge goes off, the token changes, or an hour passes.
final class BridgeApprovals {
    static let lifetime: TimeInterval = 3600
    /// After "Don't allow" the prompt stays away this long.
    static let denyPause: TimeInterval = 10

    private let lock = NSLock()
    private var approvedAt: TimeInterval?
    private var deniedAt: TimeInterval?
    var clock: () -> TimeInterval = BridgeClock.now

    var isApproved: Bool {
        lock.lock()
        defer { lock.unlock() }
        guard let date = approvedAt else { return false }
        if clock() - date >= Self.lifetime {
            approvedAt = nil
            return false
        }
        return true
    }

    func approve() {
        lock.lock()
        approvedAt = clock()
        deniedAt = nil
        lock.unlock()
    }

    func deny() {
        lock.lock()
        deniedAt = clock()
        lock.unlock()
    }

    var wasDeniedRecently: Bool {
        lock.lock()
        defer { lock.unlock() }
        guard let date = deniedAt else { return false }
        return clock() - date < Self.denyPause
    }

    func revokeAll() {
        lock.lock()
        approvedAt = nil
        deniedAt = nil
        lock.unlock()
    }
}

/// Distinct client names seen in the last 30 seconds; a sixth is turned away.
final class BridgeClients {
    static let window: TimeInterval = 30

    private let lock = NSLock()
    private var seen: [String: TimeInterval] = [:]
    var clock: () -> TimeInterval = BridgeClock.now

    /// False when this is a new client and five are already active.
    func touch(_ client: String) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        let now = clock()
        seen = seen.filter { now - $0.value < Self.window }
        if seen[client] == nil, seen.count >= BridgeLimits.maxClients { return false }
        seen[client] = now
        return true
    }

    func clear() {
        lock.lock()
        seen = [:]
        lock.unlock()
    }
}
