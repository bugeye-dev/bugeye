import Foundation
import Network
import Security

/// Formats URLSession task metrics and TLS errors as one-line summaries.
enum DialDescriber {

    /// "GET host/file → ip:port [stages] outcome · total"
    static func describe(_ metrics: URLSessionTaskMetrics?, error: Error?) -> String {
        guard let metrics, let t = metrics.transactionMetrics.last else {
            return "(no metrics)" + (error.map { " ✗ " + describe($0) } ?? "")
        }
        let method = t.request.httpMethod ?? "?"
        let remote = t.remoteAddress.map { "\($0):\(t.remotePort.map(String.init) ?? "?")" } ?? "(no connection)"
        var line = "\(method) \(shortURL(t.request.url)) → \(remote) [\(stages(for: metrics))]"
        let total = Int(metrics.taskInterval.duration * 1000)
        if let error {
            line += " ✗ \(describe(error)) · \(total)ms"
        } else if let http = t.response as? HTTPURLResponse {
            line += " HTTP \(http.statusCode) · \(bytes(t)) · \(total)ms"
        } else {
            line += " · \(total)ms"
        }
        return line
    }

    /// "dns 8ms · connect 41ms · tls 130ms · TLSv1.3 · AES128-GCM · new" — or
    /// "tls FAILED at 380ms" when the handshake started but never completed.
    static func stages(for metrics: URLSessionTaskMetrics?) -> String {
        guard let metrics, let t = metrics.transactionMetrics.last else { return "no metrics" }
        var parts: [String] = []
        if let d = ms(t.domainLookupStartDate, t.domainLookupEndDate) { parts.append("dns \(d)") }
        if let c = ms(t.connectStartDate, t.secureConnectionStartDate ?? t.connectEndDate) {
            parts.append("connect \(c)")
        } else if t.connectStartDate != nil {
            parts.append("connect FAILED at \(ms(t.connectStartDate, metrics.taskInterval.end) ?? "?")")
        }
        if let start = t.secureConnectionStartDate {
            if let end = t.secureConnectionEndDate {
                parts.append("tls \(ms(start, end) ?? "?")")
            } else {
                parts.append("tls FAILED at \(ms(start, metrics.taskInterval.end) ?? "?")")
            }
        }
        if let version = t.negotiatedTLSProtocolVersion { parts.append("TLSv\(tlsName(version))") }
        if let suite = t.negotiatedTLSCipherSuite { parts.append(cipherName(suite)) }
        parts.append(t.isReusedConnection ? "reused" : "new")
        if let proto = t.networkProtocolName { parts.append(proto) }
        return parts.joined(separator: " · ")
    }

    /// "NSURLErrorDomain -1200 An SSL error… (-9816 errSSLClosedNoNotify)"
    static func describe(_ error: Error) -> String {
        let ns = error as NSError
        var text = "\(ns.domain) \(ns.code) \(ns.localizedDescription)"
        if let stream = (ns.userInfo["_kCFStreamErrorCodeKey"] as? NSNumber)?.int32Value {
            text += " (\(stream) \(secErrorName(stream)))"
        }
        if let underlying = ns.userInfo[NSUnderlyingErrorKey] as? NSError,
           underlying.domain != ns.domain || underlying.code != ns.code {
            text += " ← \(underlying.domain) \(underlying.code)"
        }
        return text
    }

    static func tlsName(_ version: tls_protocol_version_t) -> String {
        switch version {
        case .TLSv10: return "1.0"
        case .TLSv11: return "1.1"
        case .TLSv12: return "1.2"
        case .TLSv13: return "1.3"
        case .DTLSv10: return "DTLS1.0"
        case .DTLSv12: return "DTLS1.2"
        @unknown default: return "?"
        }
    }

    static func cipherName(_ suite: tls_ciphersuite_t) -> String {
        switch suite {
        case .AES_128_GCM_SHA256: return "AES128-GCM"
        case .AES_256_GCM_SHA384: return "AES256-GCM"
        case .CHACHA20_POLY1305_SHA256: return "CHACHA20"
        case .ECDHE_RSA_WITH_AES_128_GCM_SHA256: return "ECDHE-RSA-AES128-GCM"
        case .ECDHE_RSA_WITH_AES_256_GCM_SHA384: return "ECDHE-RSA-AES256-GCM"
        case .ECDHE_ECDSA_WITH_AES_128_GCM_SHA256: return "ECDHE-ECDSA-AES128-GCM"
        case .ECDHE_ECDSA_WITH_AES_256_GCM_SHA384: return "ECDHE-ECDSA-AES256-GCM"
        default: return String(format: "cipher 0x%04x", suite.rawValue)
        }
    }

    /// Names for the Secure Transport codes that show up in `_kCFStreamErrorCodeKey`.
    static func secErrorName(_ status: OSStatus) -> String {
        switch status {
        case -9800: return "errSSLProtocol"
        case -9801: return "errSSLNegotiation"
        case -9802: return "errSSLFatalAlert"
        case -9805: return "errSSLClosedGraceful"
        case -9806: return "errSSLClosedAbort"
        case -9807: return "errSSLXCertChainInvalid"
        case -9808: return "errSSLBadCert"
        case -9814: return "errSSLCertExpired"
        case -9816: return "errSSLClosedNoNotify"
        case -9824: return "errSSLPeerHandshakeFail"
        case -9836: return "errSSLPeerProtocolVersion"
        case -9843: return "errSSLHostNameMismatch"
        default:
            if let message = SecCopyErrorMessageString(status, nil) as String? { return message }
            return ""
        }
    }

    // MARK: - Helpers

    /// host + last path component only — signed URLs carry credentials in the query.
    static func shortURL(_ url: URL?) -> String {
        guard let url else { return "?" }
        let last = url.lastPathComponent
        return "\(url.host ?? "?")/\(last == "/" ? "" : last)"
    }

    private static func ms(_ from: Date?, _ to: Date?) -> String? {
        guard let from, let to else { return nil }
        return "\(Int(to.timeIntervalSince(from) * 1000))ms"
    }

    private static func bytes(_ t: URLSessionTaskTransactionMetrics) -> String {
        let fmt = ByteCountFormatter()
        fmt.countStyle = .file
        let sent = t.countOfRequestBodyBytesSent
        let received = t.countOfResponseBodyBytesReceived
        if sent > received { return "↑\(fmt.string(fromByteCount: sent))" }
        return "↓\(fmt.string(fromByteCount: received))"
    }
}
