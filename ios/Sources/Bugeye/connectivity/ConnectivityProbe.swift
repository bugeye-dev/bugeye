import Foundation
import Network
import Security
import UIKit

struct ProbeAttempt: Identifiable {
    enum Kind: String, CaseIterable {
        case realPath = "URLSession, default TLS"
        case realPathTLS12 = "URLSession, TLS 1.2 cap"
        case perIP = "Direct to IP, TLS 1.3"
        case perIPTLS12 = "Direct to IP, TLS 1.2"

        var short: String {
            switch self {
            case .realPath: return "APP"
            case .realPathTLS12: return "APP1.2"
            case .perIP: return "IP1.3"
            case .perIPTLS12: return "IP1.2"
            }
        }
    }

    let id = UUID()
    let index: Int
    let kind: Kind
    let target: String
    let remoteIP: String?
    let ok: Bool
    let detail: String
    let error: String?
    let ms: Int
}

@MainActor
final class ConnectivityRunner: ObservableObject {
    @Published private(set) var attempts: [ProbeAttempt] = []
    @Published private(set) var isRunning = false
    @Published private(set) var status = "Idle"
    @Published private(set) var resolvedIPs: [String] = []
    @Published private(set) var environment: [String] = []

    private(set) var host = ""
    private(set) var startedAt: Date?
    private var cancelled = false

    /// Accepts a bare host, a host with a path, or a full (signed) URL.
    static func host(from text: String) -> String? {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        if trimmed.contains("://") {
            return URL(string: trimmed)?.host?.lowercased()
        }
        let host = trimmed.split(separator: "/", maxSplits: 1).first.map(String.init)?.lowercased() ?? ""
        return host.contains(".") ? host : nil
    }

    func cancel() {
        cancelled = true
        status = "Cancelling…"
    }

    func run(host: String, attemptsPerProbe: Int) async {
        guard !isRunning else { return }
        isRunning = true
        cancelled = false
        attempts = []
        resolvedIPs = []
        self.host = host
        startedAt = Date()

        status = "Reading network…"
        let systemVersion = UIDevice.current.systemVersion
        environment = await ConnectivityProbe.environmentLines(systemVersion: systemVersion)

        status = "Resolving \(host)…"
        resolvedIPs = await ConnectivityProbe.resolve(host)
        if resolvedIPs.isEmpty {
            attempts.append(
                ProbeAttempt(
                    index: 1, kind: .realPath, target: host, remoteIP: nil, ok: false,
                    detail: "DNS", error: "could not resolve \(host)", ms: 0))
        }

        for i in 1...max(1, attemptsPerProbe) where !cancelled {
            status = "URLSession path \(i)/\(attemptsPerProbe)"
            append(await ConnectivityProbe.dialURLSession(host: host, kind: .realPath, maxTLS: nil))
        }
        for i in 1...max(1, attemptsPerProbe) where !cancelled {
            status = "URLSession path, TLS 1.2 cap \(i)/\(attemptsPerProbe)"
            append(await ConnectivityProbe.dialURLSession(host: host, kind: .realPathTLS12, maxTLS: .TLSv12))
        }
        for ip in resolvedIPs.prefix(12) where !cancelled {
            for i in 1...2 where !cancelled {
                status = "IP \(ip) \(i)/2"
                append(await ConnectivityProbe.dialTLS(kind: .perIP, endpoint: ip, sni: host, maxTLS: nil))
                append(await ConnectivityProbe.dialTLS(kind: .perIPTLS12, endpoint: ip, sni: host, maxTLS: .TLSv12))
            }
        }

        status = cancelled ? "Cancelled" : "Done — \(attempts.filter { $0.ok }.count)/\(attempts.count) ok"
        isRunning = false
    }

    private func append(_ attempt: ProbeAttempt) {
        attempts.append(
            ProbeAttempt(
                index: attempts.count + 1, kind: attempt.kind, target: attempt.target,
                remoteIP: attempt.remoteIP, ok: attempt.ok, detail: attempt.detail,
                error: attempt.error, ms: attempt.ms))
    }

    // MARK: - Summaries

    struct Tally: Identifiable {
        let id: String
        let ok: Int
        let total: Int
        var text: String { "\(ok)/\(total)" }
        var allGood: Bool { ok == total }
    }

    func tallyByKind() -> [Tally] {
        ProbeAttempt.Kind.allCases.compactMap { kind in
            let rows = attempts.filter { $0.kind == kind }
            guard !rows.isEmpty else { return nil }
            return Tally(id: kind.rawValue, ok: rows.filter { $0.ok }.count, total: rows.count)
        }
    }

    func tallyByIP(kind: ProbeAttempt.Kind) -> [Tally] {
        let rows = attempts.filter { $0.kind == kind }
        let ips = rows.compactMap { $0.remoteIP ?? ($0.kind == .perIP ? $0.target : nil) }
        var seen: [String] = []
        for ip in ips where !seen.contains(ip) { seen.append(ip) }
        return seen.map { ip in
            let mine = rows.filter { ($0.remoteIP ?? $0.target) == ip }
            return Tally(id: ip, ok: mine.filter { $0.ok }.count, total: mine.count)
        }
    }

    struct IPComparison: Identifiable {
        let id: String
        let tls13: Tally
        let tls12: Tally
    }

    func perIPComparison() -> [IPComparison] {
        let ips =
            resolvedIPs.isEmpty
            ? Array(Set(attempts.filter { $0.kind == .perIP || $0.kind == .perIPTLS12 }.map { $0.target })).sorted()
            : resolvedIPs
        return ips.compactMap { ip in
            let rows13 = attempts.filter { $0.kind == .perIP && $0.target == ip }
            let rows12 = attempts.filter { $0.kind == .perIPTLS12 && $0.target == ip }
            guard !rows13.isEmpty || !rows12.isEmpty else { return nil }
            return IPComparison(
                id: ip,
                tls13: Tally(id: ip + "-13", ok: rows13.filter { $0.ok }.count, total: rows13.count),
                tls12: Tally(id: ip + "-12", ok: rows12.filter { $0.ok }.count, total: rows12.count))
        }
    }

    /// Grouped by first two octets: resets cluster by address range, which is what AWS can act on.
    func perPrefixComparison() -> [IPComparison] {
        var order: [String] = []
        var rows13: [String: [ProbeAttempt]] = [:]
        var rows12: [String: [ProbeAttempt]] = [:]
        for a in attempts where a.kind == .perIP || a.kind == .perIPTLS12 {
            let prefix = a.target.split(separator: ".").prefix(2).joined(separator: ".") + ".x.x"
            if !order.contains(prefix) { order.append(prefix) }
            if a.kind == .perIP { rows13[prefix, default: []].append(a) } else { rows12[prefix, default: []].append(a) }
        }
        return order.map { prefix in
            let r13 = rows13[prefix] ?? []
            let r12 = rows12[prefix] ?? []
            return IPComparison(
                id: prefix,
                tls13: Tally(id: prefix + "-13", ok: r13.filter { $0.ok }.count, total: r13.count),
                tls12: Tally(id: prefix + "-12", ok: r12.filter { $0.ok }.count, total: r12.count))
        }
    }

    func report() -> String {
        let formatter = DateFormatter()
        formatter.dateFormat = "yyyy-MM-dd HH:mm:ss"
        var lines: [String] = []
        lines.append("Connection test — \(formatter.string(from: startedAt ?? Date()))")
        lines.append("Host: \(host)")
        lines.append(contentsOf: environment)
        lines.append("Resolved IPs (\(resolvedIPs.count)): \(resolvedIPs.joined(separator: ", "))")
        lines.append("")
        lines.append("SUMMARY")
        for tally in tallyByKind() { lines.append("  \(tally.id): \(tally.text) ok") }
        let appIPs = tallyByIP(kind: .realPath)
        if !appIPs.isEmpty {
            lines.append("  URLSession path by IP: " + appIPs.map { "\($0.id) \($0.text)" }.joined(separator: ", "))
        }
        let appIPs12 = tallyByIP(kind: .realPathTLS12)
        if !appIPs12.isEmpty {
            lines.append(
                "  URLSession path TLS1.2 by IP: " + appIPs12.map { "\($0.id) \($0.text)" }.joined(separator: ", "))
        }
        let comparison = perIPComparison()
        if !comparison.isEmpty {
            lines.append("  Direct by IP (TLS 1.3 vs TLS 1.2):")
            for row in comparison {
                lines.append("    \(row.id)  TLS1.3 \(row.tls13.text)  TLS1.2 \(row.tls12.text)")
            }
            lines.append("  Direct by address block:")
            for row in perPrefixComparison() {
                lines.append("    \(row.id)  TLS1.3 \(row.tls13.text)  TLS1.2 \(row.tls12.text)")
            }
        }
        lines.append("")
        lines.append("ATTEMPTS")
        for a in attempts {
            let mark = a.ok ? "ok " : "FAIL"
            let where_ = a.remoteIP ?? a.target
            lines.append(
                "  #\(a.index) \(a.kind.short) → \(where_) \(mark) \(a.ms)ms  \(a.error ?? a.detail)"
                    + (a.error != nil ? "  [\(a.detail)]" : ""))
        }
        return lines.joined(separator: "\n")
    }
}

// MARK: - Dials

enum ConnectivityProbe {

    /// Single-shot latch for continuations that several callbacks could resume.
    private final class Once: @unchecked Sendable {
        private var done = false
        private let lock = NSLock()
        func first() -> Bool {
            lock.lock(); defer { lock.unlock() }
            if done { return false }
            done = true
            return true
        }
    }

    /// Hands back the outcome once the task's metrics have arrived too, whichever comes first.
    /// If the metrics never come, the outcome goes out after `grace` without them.
    final class MetricsSink: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
        typealias Result = (status: Int, error: Error?, metrics: URLSessionTaskMetrics?)

        private let lock = NSLock()
        private let grace: TimeInterval
        private var metrics: URLSessionTaskMetrics?
        private var outcome: (status: Int, error: Error?)?
        private var waiter: CheckedContinuation<Result, Never>?
        private var delivered = false

        init(grace: TimeInterval = 3) { self.grace = grace }

        func urlSession(_ session: URLSession, task: URLSessionTask, didFinishCollecting metrics: URLSessionTaskMetrics)
        {
            lock.lock()
            self.metrics = metrics
            lock.unlock()
            deliver(force: false)
        }

        func complete(status: Int, error: Error?) {
            lock.lock()
            outcome = (status, error)
            lock.unlock()
            deliver(force: false)
            DispatchQueue.global().asyncAfter(deadline: .now() + grace) { [self] in deliver(force: true) }
        }

        func result() async -> Result {
            await withCheckedContinuation { continuation in
                lock.lock()
                waiter = continuation
                lock.unlock()
                deliver(force: false)
            }
        }

        private func deliver(force: Bool) {
            lock.lock()
            guard !delivered, let waiter, let outcome, metrics != nil || force else {
                lock.unlock()
                return
            }
            delivered = true
            self.waiter = nil
            let result: Result = (outcome.status, outcome.error, metrics)
            lock.unlock()
            waiter.resume(returning: result)
        }
    }

    private final class LastWaiting: @unchecked Sendable {
        private let lock = NSLock()
        private var reason: String?
        var value: String? {
            lock.lock(); defer { lock.unlock() }
            return reason
        }
        func set(_ text: String) {
            lock.lock(); reason = text; lock.unlock()
        }
    }

    // MARK: Environment

    static func environmentLines(systemVersion: String) async -> [String] {
        let path = await currentPath()
        let interface: String
        if path.usesInterfaceType(.wifi) {
            interface = "Wi-Fi"
        } else if path.usesInterfaceType(.cellular) {
            interface = "Cellular"
        } else if path.usesInterfaceType(.wiredEthernet) {
            interface = "Ethernet"
        } else {
            interface = "\(path.availableInterfaces.map { "\($0.type)" })"
        }
        let info = Bundle.main.infoDictionary
        let version = info?["CFBundleShortVersionString"] as? String ?? "?"
        let build = info?["CFBundleVersion"] as? String ?? "?"
        return [
            "iOS \(systemVersion) · \(deviceModel()) · app \(version) (\(build))",
            "Interface: \(interface) · status \(path.status) · IPv4 \(path.supportsIPv4) · IPv6 \(path.supportsIPv6)"
                + " · expensive \(path.isExpensive) · constrained \(path.isConstrained)"
        ]
    }

    private static func currentPath() async -> NWPath {
        await withCheckedContinuation { continuation in
            let monitor = NWPathMonitor()
            let once = Once()
            monitor.pathUpdateHandler = { path in
                guard once.first() else { return }
                monitor.cancel()
                continuation.resume(returning: path)
            }
            monitor.start(queue: .global())
        }
    }

    private static func deviceModel() -> String {
        var system = utsname()
        uname(&system)
        return withUnsafePointer(to: &system.machine) {
            $0.withMemoryRebound(to: CChar.self, capacity: 1) { String(cString: $0) }
        }
    }

    // MARK: DNS

    /// Resolver order, IPv4 and IPv6: the same list the session's connections choose from.
    static func resolve(_ host: String) async -> [String] {
        await withCheckedContinuation { continuation in
            DispatchQueue.global(qos: .userInitiated).async {
                continuation.resume(returning: resolveSync(host))
            }
        }
    }

    private static func resolveSync(_ host: String) -> [String] {
        var hints = addrinfo(
            ai_flags: AI_ADDRCONFIG, ai_family: AF_UNSPEC, ai_socktype: SOCK_STREAM,
            ai_protocol: IPPROTO_TCP, ai_addrlen: 0, ai_canonname: nil, ai_addr: nil, ai_next: nil)
        var result: UnsafeMutablePointer<addrinfo>?
        guard getaddrinfo(host, "443", &hints, &result) == 0, let first = result else { return [] }
        defer { freeaddrinfo(first) }
        var ips: [String] = []
        var cursor: UnsafeMutablePointer<addrinfo>? = first
        while let entry = cursor {
            var buffer = [CChar](repeating: 0, count: Int(NI_MAXHOST))
            if getnameinfo(
                entry.pointee.ai_addr, entry.pointee.ai_addrlen,
                &buffer, socklen_t(buffer.count), nil, 0, NI_NUMERICHOST) == 0
            {
                let ip = String(cString: buffer)
                if !ips.contains(ip) { ips.append(ip) }
            }
            cursor = entry.pointee.ai_next
        }
        return ips
    }

    // MARK: URLSession path

    static func dialURLSession(
        host: String, kind: ProbeAttempt.Kind,
        maxTLS: tls_protocol_version_t?
    ) async -> ProbeAttempt {
        guard let url = URL(string: "https://\(host)/") else {
            return ProbeAttempt(
                index: 0, kind: kind, target: host, remoteIP: nil, ok: false,
                detail: "", error: "bad host", ms: 0)
        }
        let config = URLSessionConfiguration.ephemeral
        config.urlCache = nil
        config.timeoutIntervalForRequest = 15
        config.waitsForConnectivity = false
        if let maxTLS { config.tlsMaximumSupportedProtocolVersion = maxTLS }
        let sink = MetricsSink()
        let session = URLSession(configuration: config, delegate: sink, delegateQueue: nil)
        var request = URLRequest(url: url)
        request.httpMethod = "HEAD"
        let start = Date()
        session.dataTask(with: request) { _, response, error in
            sink.complete(status: (response as? HTTPURLResponse)?.statusCode ?? -1, error: error)
        }.resume()
        let outcome = await sink.result()
        session.finishTasksAndInvalidate()
        let elapsed = Int(Date().timeIntervalSince(start) * 1000)
        let remote = outcome.metrics?.transactionMetrics.last?.remoteAddress
        let stages = DialDescriber.stages(for: outcome.metrics)
        if let error = outcome.error {
            return ProbeAttempt(
                index: 0, kind: kind, target: host, remoteIP: remote, ok: false,
                detail: stages, error: DialDescriber.describe(error), ms: elapsed)
        }
        return ProbeAttempt(
            index: 0, kind: kind, target: host, remoteIP: remote, ok: true,
            detail: "HTTP \(outcome.status) · \(stages)", error: nil, ms: elapsed)
    }

    // MARK: Direct TLS dial (NWConnection)

    /// `maxTLS = .TLSv12` forces the small classical handshake.
    static func dialTLS(
        kind: ProbeAttempt.Kind, endpoint: String, sni: String,
        maxTLS: tls_protocol_version_t?
    ) async -> ProbeAttempt {
        let tlsOptions = NWProtocolTLS.Options()
        sec_protocol_options_set_tls_server_name(tlsOptions.securityProtocolOptions, sni)
        if let maxTLS {
            sec_protocol_options_set_max_tls_protocol_version(tlsOptions.securityProtocolOptions, maxTLS)
        }
        let parameters = NWParameters(tls: tlsOptions)
        let connection = NWConnection(host: NWEndpoint.Host(endpoint), port: 443, using: parameters)
        let start = Date()
        let once = Once()
        let waiting = LastWaiting()

        let outcome: (ok: Bool, detail: String, error: String?, remote: String?) = await withCheckedContinuation {
            continuation in
            connection.stateUpdateHandler = { state in
                switch state {
                case .ready:
                    guard once.first() else { return }
                    var detail = "TLS ok"
                    if let metadata = connection.metadata(definition: NWProtocolTLS.definition)
                        as? NWProtocolTLS.Metadata
                    {
                        let version = sec_protocol_metadata_get_negotiated_tls_protocol_version(
                            metadata.securityProtocolMetadata)
                        let suite = sec_protocol_metadata_get_negotiated_tls_ciphersuite(
                            metadata.securityProtocolMetadata)
                        detail = "TLSv\(DialDescriber.tlsName(version)) · \(DialDescriber.cipherName(suite))"
                    }
                    let remote = remoteIP(of: connection)
                    connection.cancel()
                    continuation.resume(returning: (true, detail, nil, remote))
                case .failed(let error):
                    guard once.first() else { return }
                    let remote = remoteIP(of: connection)
                    connection.cancel()
                    continuation.resume(returning: (false, "failed", describe(error), remote))
                case .waiting(let error):
                    // The connection can still recover, so only the timeout gives up.
                    waiting.set(describe(error))
                default:
                    break
                }
            }
            connection.start(queue: DispatchQueue.global(qos: .userInitiated))
            DispatchQueue.global().asyncAfter(deadline: .now() + 15) {
                guard once.first() else { return }
                connection.cancel()
                if let reason = waiting.value {
                    continuation.resume(returning: (false, "waiting", "waiting: \(reason)", nil))
                } else {
                    continuation.resume(returning: (false, "timeout", "no handshake result within 15 s", nil))
                }
            }
        }
        let elapsed = Int(Date().timeIntervalSince(start) * 1000)
        return ProbeAttempt(
            index: 0, kind: kind, target: endpoint, remoteIP: outcome.remote, ok: outcome.ok,
            detail: outcome.detail, error: outcome.error, ms: elapsed)
    }

    private static func remoteIP(of connection: NWConnection) -> String? {
        guard let endpoint = connection.currentPath?.remoteEndpoint else { return nil }
        if case .hostPort(let host, _) = endpoint { return "\(host)" }
        return "\(endpoint)"
    }

    private static func describe(_ error: NWError) -> String {
        switch error {
        case .posix(let code):
            return "posix \(code.rawValue) \(String(cString: strerror(code.rawValue)))"
        case .tls(let status):
            return "tls \(status) \(DialDescriber.secErrorName(status))"
        case .dns(let code):
            return "dns \(code)"
        default:
            return "\(error)"
        }
    }
}

/// One row of the attempts list: a single attempt, or identical failures folded together.
enum ProbeItem: Identifiable {
    case single(ProbeAttempt)
    case failureGroup(error: String, family: String?, attempts: [ProbeAttempt])

    var id: String {
        switch self {
        case .single(let attempt): return "a\(attempt.id)"
        case .failureGroup(_, _, let attempts): return "g\(attempts[0].id)"
        }
    }

    /// "This network has no route to the server · IPv6 · 3 addresses · 12 attempts".
    var groupTitle: String {
        guard case .failureGroup(let error, let family, let attempts) = self else { return "" }
        let addresses = Set(attempts.map { $0.remoteIP ?? $0.target }).count
        var parts = [error.trimmingCharacters(in: CharacterSet(charactersIn: "."))]
        if let family {
            parts.append(family)
            parts.append(counted(addresses, "address", many: "addresses"))
        }
        parts.append(counted(attempts.count, "attempt"))
        return parts.joined(separator: " · ")
    }

    /// Failures with the same message and address family fold into one item; a lone failure stays single.
    static func items(_ attempts: [ProbeAttempt]) -> [ProbeItem] {
        struct Key: Hashable {
            let error: String
            let family: String?
        }
        func key(_ attempt: ProbeAttempt) -> Key? {
            guard !attempt.ok, let error = attempt.error else { return nil }
            return Key(error: error, family: family(of: attempt))
        }
        var groups: [Key: [ProbeAttempt]] = [:]
        for attempt in attempts {
            if let key = key(attempt) { groups[key, default: []].append(attempt) }
        }
        var shown = Set<Key>()
        return attempts.compactMap { attempt in
            guard let key = key(attempt), let group = groups[key], group.count > 1 else { return .single(attempt) }
            return shown.insert(key).inserted
                ? .failureGroup(error: key.error, family: key.family, attempts: group) : nil
        }
    }

    private static func family(of attempt: ProbeAttempt) -> String? {
        let address = attempt.remoteIP ?? attempt.target
        if address.contains(":") { return "IPv6" }
        if !address.isEmpty, address.allSatisfy({ $0.isNumber || $0 == "." }) { return "IPv4" }
        return nil
    }
}
