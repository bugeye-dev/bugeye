import Foundation

final class NetworkCapture: URLProtocol {
    private static let handledKey = "dev.bugeye.handled"
    /// Display capture cap. Capping is done by bounding what we keep, never by trusting
    /// Content-Length — chunked responses report -1.
    static let bodyCap = 1_048_576

    private let lock = NSLock()
    private var innerSession: URLSession?
    private var innerTask: URLSessionDataTask?
    private var record: HttpExchange?
    private var accumulated = Data()
    private var totalBytes = 0
    private var isStopped = false
    /// Guarantees exactly one terminal outcome per load: a second terminal callback to `client`
    /// is undefined behaviour in the URL loading system.
    private var isFinalized = false
    /// The thread and run-loop modes `startLoading` ran in; challenges are relayed to the client
    /// there. Guarded by `lock`.
    private var clientThread: Thread?
    private var clientModes = [RunLoop.Mode.default.rawValue]
    /// The inner session's answer to a server challenge that is still waiting on the app's own
    /// session. Resolved exactly once, by whichever comes first: a sender method or `stopLoading`.
    /// Guarded by `lock`.
    private var pendingChallenge: ((URLSession.AuthChallengeDisposition, URLCredential?) -> Void)?

    private func withLock<T>(_ body: () -> T) -> T {
        lock.lock()
        defer { lock.unlock() }
        return body()
    }

    // MARK: - URLProtocol

    override class func canInit(with request: URLRequest) -> Bool {
        guard URLProtocol.property(forKey: handledKey, in: request) == nil,
              let scheme = request.url?.scheme?.lowercased() else { return false }
        guard scheme == "http" || scheme == "https" else { return false }
        // CFNetwork asks about a WebSocket's opening request with an http(s) URL and an upgrade
        // header. A data task cannot carry that socket, so leave it to the system.
        let upgrade = request.value(forHTTPHeaderField: "Upgrade")?.trimmingCharacters(in: .whitespaces)
        return upgrade?.caseInsensitiveCompare("websocket") != .orderedSame
    }

    /// Never claims WebSocket tasks, whatever their request looks like.
    override class func canInit(with task: URLSessionTask) -> Bool {
        if task is URLSessionWebSocketTask { return false }
        guard let request = task.currentRequest ?? task.originalRequest else { return false }
        return canInit(with: request)
    }

    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        // Challenges are relayed to the client on this thread (see `deliverChallenge`). Only a
        // thread that is inside a run loop right now (`currentMode` set) can be trusted to run
        // the hop later; a bare GCD worker is not remembered, so the relay uses the main thread.
        let mode = RunLoop.current.currentMode?.rawValue
        let thread: Thread? = mode == nil ? nil : Thread.current
        withLock { clientThread = thread; clientModes = [mode ?? RunLoop.Mode.default.rawValue] }
        guard let mutableRequest = (request as NSURLRequest).mutableCopy() as? NSMutableURLRequest else {
            client?.urlProtocol(self, didFailWithError: URLError(.unknown))
            return
        }
        let bodyState = Self.extractBody(from: request, substitutingInto: mutableRequest)
        var transaction = HttpExchange(request: request, requestBody: bodyState)
        let rule = MockBook.shared.firstMatch(method: transaction.method, url: transaction.url,
                                              headers: transaction.requestHeaders)
        if let rule {
            transaction.mockRuleName = rule.name
            transaction.mockRuleId = rule.id
            transaction.injectedLatencyMs = rule.delayMs
            if case .passthrough = rule.action { transaction.mockReachedNetwork = true }
        }
        withLock { record = transaction }
        TrafficLog.shared.insert(transaction)

        guard let rule else {
            passThrough(mutableRequest)
            return
        }
        let work: () -> Void = { [weak self] in
            guard let self else { return }
            self.apply(rule: rule, request: mutableRequest)
        }
        if rule.delayMs > 0 {
            DispatchQueue.global().asyncAfter(deadline: .now() + .milliseconds(rule.delayMs), execute: work)
        } else {
            DispatchQueue.global().async(execute: work)
        }
    }

    override func stopLoading() {
        // A challenge still waiting on the app must be answered, or the inner task never ends.
        resolveChallenge(.cancelAuthenticationChallenge, nil)
        let (session, task) = withLock { () -> (URLSession?, URLSessionDataTask?) in
            isStopped = true
            let session = innerSession
            let task = innerTask
            innerSession = nil
            innerTask = nil
            return (session, task)
        }
        task?.cancel()
        session?.finishTasksAndInvalidate()
    }

    // MARK: - Record updates

    /// Applies a non-terminal change (e.g. response headers arriving).
    private func updateRecord(_ mutate: (inout HttpExchange) -> Void) {
        withLock {
            guard var transaction = record else { return }
            mutate(&transaction)
            record = transaction
        }
    }

    /// Applies the terminal change and pushes it to the store, once. Returns nil when the load was
    /// already finalised, so callers know to skip their client callback too.
    /// `mutate` runs with the lock held — reading `totalBytes`/`accumulated` inside it is correct.
    @discardableResult
    private func completeRecord(_ mutate: (inout HttpExchange) -> Void) -> HttpExchange? {
        let updated: HttpExchange? = withLock {
            guard !isFinalized, var transaction = record else { return nil }
            isFinalized = true
            mutate(&transaction)
            record = transaction
            return transaction
        }
        if let updated {
            TrafficLog.shared.update(updated)
        }
        return updated
    }

    /// Must be called with `lock` held.
    private func lockedResponseBodyState(contentType: String?, contentEncoding: String?) -> PayloadState {
        Self.payloadState(of: accumulated, totalBytes: totalBytes, contentType: contentType,
                          contentEncoding: contentEncoding)
    }

    // MARK: - Body classification

    enum BodyKind: Equatable {
        /// The type names text: kept as text.
        case text
        /// Any other type, or none: the bytes decide (see ``looksLikeText(_:)``).
        case sniff
    }

    /// Text when the `Content-Type` is `text/*`, or its subtype contains `json`, `xml`,
    /// `javascript`, `graphql`, `ndjson`, `event-stream` or `jwt` (so `+json` suffixes and
    /// `x-amz-json-1.1` count), or it is a form. Anything else, or no type, is `sniff`: the type
    /// name alone never makes a body binary.
    static func bodyKind(contentType: String?) -> BodyKind {
        guard let essence = contentType?.split(separator: ";").first?.trimmingCharacters(in: .whitespaces).lowercased(),
              !essence.isEmpty else { return .sniff }
        let parts = essence.split(separator: "/", maxSplits: 1).map(String.init)
        let type = parts.first ?? ""
        let subtype = parts.count > 1 ? parts[1] : ""
        if type == "text" || subtype == "x-www-form-urlencoded" { return .text }
        let textMarkers = ["json", "xml", "javascript", "graphql", "ndjson", "event-stream", "jwt"]
        return textMarkers.contains { subtype.contains($0) } ? .text : .sniff
    }

    /// How much of a body the text check looks at.
    static let sniffLength = 8_192

    /// True when the first 8 KiB is valid UTF-8 with no NUL byte. A multi-byte character cut by
    /// the 8 KiB boundary does not count against it.
    static func looksLikeText(_ data: Data) -> Bool {
        let head = data.prefix(sniffLength)
        if head.contains(0) { return false }
        if String(data: head, encoding: .utf8) != nil { return true }
        guard data.count > sniffLength else { return false }
        for cut in 1...3 where head.count > cut {
            if String(data: head.dropLast(cut), encoding: .utf8) != nil { return true }
        }
        return false
    }

    /// The content encoding still on the bytes we captured, or nil. URLSession removes `gzip`,
    /// `deflate` and `br` before the data reaches us (the header stays), so those are plain bytes.
    /// Any other encoding (`zstd`, `compress`, ...) is still applied. A `gzip` or `zstd` body that
    /// still starts with its magic number was not decoded either.
    static func remainingEncoding(header: String?, data: Data) -> String? {
        guard let header else { return nil }
        let names = header.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces).lowercased() }
            .filter { !$0.isEmpty && $0 != "identity" }
        for name in names {
            switch name {
            case "gzip", "x-gzip":
                if data.starts(with: [0x1f, 0x8b]) { return name }
            case "deflate", "br":
                continue
            case "zstd":
                if data.starts(with: [0x28, 0xb5, 0x2f, 0xfd]) { return name }
            default:
                return name
            }
        }
        return nil
    }

    /// What to keep of a body. `data` holds at most the first `bodyCap` bytes; `totalBytes` is the
    /// full size. Text is kept up to the cap. A binary body up to the cap is kept as base64, so a
    /// HAR can carry it; over the cap only its size is recorded. A body still content-encoded
    /// (`contentEncoding` is the response header) is binary with reason `encoded: <name>`.
    static func payloadState(of data: Data, totalBytes: Int, contentType: String?,
                             contentEncoding: String? = nil) -> PayloadState {
        if totalBytes == 0 { return .absent }
        let base64 = totalBytes <= bodyCap ? data.base64EncodedString() : nil
        if let name = remainingEncoding(header: contentEncoding, data: data) {
            return .binary(bytes: totalBytes, base64: base64, reason: "encoded: \(name)")
        }
        let isText = bodyKind(contentType: contentType) == .text || looksLikeText(data)
        if !isText { return .binary(bytes: totalBytes, base64: base64) }
        if totalBytes > bodyCap { return .tooLarge(bytes: totalBytes) }
        return .captured(text: String(decoding: data, as: UTF8.self), bytes: totalBytes)
    }

    private static func elapsedMs(since start: Date) -> Int {
        max(0, Int(Date().timeIntervalSince(start) * 1000))
    }

    // MARK: - Mock rules

    private func apply(rule: MockRule, request: NSMutableURLRequest) {
        guard !withLock({ isStopped }) else { return }
        switch rule.action {
        case .fail(let failure, let failureMessage):
            let message = failureMessage?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            // Still a URLError, so the app's error handling takes the same path as a real drop.
            let error = failure.urlError(message: message)
            let finished = completeRecord { transaction in
                transaction.state = .failed
                transaction.durationMs = Self.elapsedMs(since: transaction.startedAt)
                transaction.errorDescription = "Mocked failure (\(rule.name))" + (message.isEmpty ? "" : ": \(message)")
            }
            if finished != nil {
                client?.urlProtocol(self, didFailWithError: error)
            }
        case .respond(let statusCode, let headers, let body, let encoding):
            serveMock(statusCode: statusCode, headers: headers, body: body, encoding: encoding)
        case .passthrough:
            passThrough(request)
        }
    }

    private func serveMock(statusCode: Int, headers: [MockHeader], body: String, encoding: MockBodyEncoding) {
        // Only the rule's own headers are sent: no implicit Content-Type. Repeats are joined.
        var fields: [String: String] = [:]
        for header in headers {
            if let existing = fields.first(where: { $0.key.caseInsensitiveCompare(header.name) == .orderedSame }) {
                fields[existing.key] = existing.value + ", " + header.value
            } else {
                fields[header.name] = header.value
            }
        }
        guard let url = request.url,
              let response = HTTPURLResponse(url: url,
                                             statusCode: statusCode,
                                             httpVersion: "HTTP/1.1",
                                             headerFields: fields) else {
            let error = URLError(.badServerResponse)
            if completeRecord({ $0.state = .failed; $0.errorDescription = error.localizedDescription }) != nil {
                client?.urlProtocol(self, didFailWithError: error)
            }
            return
        }
        let bodyData: Data
        if encoding == .base64 {
            bodyData = Data(base64Encoded: body, options: .ignoreUnknownCharacters) ?? Data()
        } else {
            bodyData = Data(body.utf8)
        }
        let bodyState = Self.payloadState(of: bodyData.prefix(Self.bodyCap), totalBytes: bodyData.count,
                                          contentType: fields.first { $0.key.caseInsensitiveCompare("Content-Type") == .orderedSame }?.value)
        let finished = completeRecord { transaction in
            transaction.state = .completed
            transaction.statusCode = statusCode
            transaction.responseHeaders = headers.map { HeaderPair(name: $0.name, value: $0.value) }
            transaction.responseBody = bodyState
            transaction.responseBytes = bodyData.count
            let elapsed = Self.elapsedMs(since: transaction.startedAt)
            transaction.timeToHeadersMs = elapsed
            transaction.durationMs = elapsed
        }
        guard finished != nil else { return }
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        if !bodyData.isEmpty {
            client?.urlProtocol(self, didLoad: bodyData)
        }
        client?.urlProtocolDidFinishLoading(self)
    }

    // MARK: - Pass-through

    private func passThrough(_ mutableRequest: NSMutableURLRequest) {
        URLProtocol.setProperty(true, forKey: Self.handledKey, in: mutableRequest)
        let configuration = URLSessionConfiguration.default
        configuration.timeoutIntervalForRequest = 30
        // The inner session has no custom protocolClasses, so it cannot re-enter this protocol.
        let session = URLSession(configuration: configuration, delegate: self, delegateQueue: nil)
        let task = session.dataTask(with: mutableRequest as URLRequest)
        let shouldStart: Bool = withLock {
            guard !isStopped else { return false }
            innerSession = session
            innerTask = task
            return true
        }
        guard shouldStart else {
            task.cancel()
            session.finishTasksAndInvalidate()
            return
        }
        task.resume()
    }

    // MARK: - Request body capture

    /// CFNetwork converts `httpBody` Data into `httpBodyStream` before a URLProtocol ever sees the
    /// request, so "skip streamed bodies" would lose every POST payload. Instead the stream is read
    /// and the bytes are substituted back as `httpBody` on the inner request — the upload proceeds
    /// byte-identically. Calls with an in-memory JSON/form body are captured in full; large streamed uploads
    /// are recorded by size only.
    private static func extractBody(from request: URLRequest, substitutingInto inner: NSMutableURLRequest) -> PayloadState {
        let contentType = request.value(forHTTPHeaderField: "Content-Type")
        if let body = request.httpBody, !body.isEmpty {
            return bodyState(from: body, contentType: contentType)
        }
        guard let stream = request.httpBodyStream else { return .absent }
        var data = Data()
        stream.open()
        defer { stream.close() }
        let chunkSize = 65_536
        var buffer = [UInt8](repeating: 0, count: chunkSize)
        while stream.hasBytesAvailable {
            let read = stream.read(&buffer, maxLength: chunkSize)
            if read <= 0 { break }
            data.append(buffer, count: read)
        }
        guard !data.isEmpty else { return .absent }
        inner.httpBodyStream = nil
        inner.httpBody = data
        return bodyState(from: data, contentType: contentType)
    }

    private static func bodyState(from data: Data, contentType: String?) -> PayloadState {
        payloadState(of: data.prefix(bodyCap), totalBytes: data.count, contentType: contentType)
    }
}

// MARK: - Inner session delegate — streams to the client while keeping a capped copy

extension NetworkCapture: URLSessionDataDelegate {
    func urlSession(_ session: URLSession,
                    dataTask: URLSessionDataTask,
                    didReceive response: URLResponse,
                    completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
        if let http = response as? HTTPURLResponse {
            let headers = HeaderPair.pairs(fromResponseFields: http.allHeaderFields)
            updateRecord { transaction in
                transaction.statusCode = http.statusCode
                transaction.responseHeaders = headers
                transaction.timeToHeadersMs = Self.elapsedMs(since: transaction.startedAt)
            }
        }
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        completionHandler(.allow)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        withLock {
            totalBytes += data.count
            let remaining = Self.bodyCap - accumulated.count
            if remaining > 0 {
                accumulated.append(data.prefix(remaining))
            }
        }
        // Always forward the full data untouched — capture must never alter real traffic.
        client?.urlProtocol(self, didLoad: data)
    }

    func urlSession(_ session: URLSession,
                    task: URLSessionTask,
                    willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest,
                    completionHandler: @escaping (URLRequest?) -> Void) {
        // Record the hop as its own completed row, then let the inner session follow the redirect
        // normally. Short-circuiting it back to the outer client instead risks breaking real
        // redirects, which is a much worse trade than losing a little fidelity.
        recordRedirectHop(response)
        completionHandler(request)
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        withLock {
            if innerSession === session { innerSession = nil }
            innerTask = nil
        }
        session.finishTasksAndInvalidate()

        let stoppedByLoader = withLock { isStopped }
        let updated = completeRecord { transaction in
            transaction.durationMs = Self.elapsedMs(since: transaction.startedAt)
            transaction.responseBytes = self.totalBytes                 // lock held
            transaction.responseBody = self.lockedResponseBodyState(      // lock held
                contentType: transaction.responseHeader("Content-Type"),
                contentEncoding: transaction.responseHeader("Content-Encoding"))
            if stoppedByLoader {
                transaction.state = .failed
                transaction.errorDescription = "Cancelled"
            } else if let error {
                transaction.state = .failed
                transaction.errorDescription = error.localizedDescription
            } else {
                transaction.state = .completed
            }
        }
        if let updated { CrashCapture.networkBreadcrumb(for: updated) }
        // After stopLoading() the loading system has torn this instance down; messaging the
        // client at that point is undefined behaviour.
        guard !stoppedByLoader, updated != nil else { return }
        if let error {
            client?.urlProtocol(self, didFailWithError: error)
        } else {
            client?.urlProtocolDidFinishLoading(self)
        }
    }

    private func recordRedirectHop(_ response: HTTPURLResponse) {
        guard let current = withLock({ record }) else { return }
        // A fresh id: identifiers attached to list rows must never be reused .
        var hop = HttpExchange(request: request,
                                          requestBody: current.requestBody,
                                          startedAt: current.startedAt)
        hop.state = .completed
        hop.isRedirectHop = true
        hop.statusCode = response.statusCode
        hop.responseHeaders = HeaderPair.pairs(fromResponseFields: response.allHeaderFields)
        let elapsed = Self.elapsedMs(since: current.startedAt)
        hop.timeToHeadersMs = elapsed
        hop.durationMs = elapsed
        hop.mockRuleName = current.mockRuleName
        hop.mockRuleId = current.mockRuleId
        hop.mockReachedNetwork = current.mockReachedNetwork
        TrafficLog.shared.insert(hop)
    }
}

// MARK: - Authentication challenges
//
// The inner session makes the real request, so it is the one the server challenges. The app
// would never see those challenges (pinning, self-signed staging servers, client certificates,
// Basic/Digest/NTLM) unless they are handed to the app's own session. This is the standard
// URLProtocol relay: park the inner session's completion handler, hand the client a challenge
// whose sender is this protocol, and answer the inner handler with whatever the client decides.

extension NetworkCapture: URLAuthenticationChallengeSender {
    func urlSession(_ session: URLSession,
                    task: URLSessionTask,
                    didReceive challenge: URLAuthenticationChallenge,
                    completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void) {
        var superseded: ((URLSession.AuthChallengeDisposition, URLCredential?) -> Void)?
        let target: (thread: Thread, modes: [String])? = withLock {
            guard !isStopped else { return nil }
            superseded = pendingChallenge
            pendingChallenge = completionHandler
            return Self.relayTarget(clientThread: clientThread, clientModes: clientModes)
        }
        guard let target else {
            completionHandler(.cancelAuthenticationChallenge, nil)
            return
        }
        // A task issues one challenge at a time, so this is only defensive.
        superseded?(.cancelAuthenticationChallenge, nil)
        // Rebuilt rather than wrapped (`init(authenticationChallenge:sender:)`), and without the
        // inner `failureResponse`/`error`: with either present the client never answers through our
        // sender and the load hangs (observed on the iOS 26 simulator). The app's delegate still
        // gets the protection space, previous failure count and proposed credential.
        let forwarded = URLAuthenticationChallenge(protectionSpace: challenge.protectionSpace,
                                                   proposedCredential: challenge.proposedCredential,
                                                   previousFailureCount: challenge.previousFailureCount,
                                                   failureResponse: nil,
                                                   error: nil,
                                                   sender: self)
        perform(#selector(deliverChallenge(_:)), on: target.thread, with: forwarded, waitUntilDone: false, modes: target.modes)
    }

    /// Where to deliver a challenge: the thread `startLoading` ran on, as in Apple's
    /// CustomHTTPProtocol sample. If that thread is gone, or never had a live run loop, the hop
    /// would never fire and the load would hang until its timeout, so use the main thread, which
    /// always runs one.
    static func relayTarget(clientThread: Thread?, clientModes: [String]) -> (thread: Thread, modes: [String]) {
        if let clientThread, clientThread.isExecuting, !clientThread.isFinished {
            return (clientThread, clientModes)
        }
        return (Thread.main, [RunLoop.Mode.default.rawValue, RunLoop.Mode.tracking.rawValue])
    }

    /// Runs on the relay thread (see `relayTarget`): that is where the loading system
    /// expects to be messaged about a challenge, and where it reports the answer back.
    @objc private func deliverChallenge(_ challenge: URLAuthenticationChallenge) {
        // Stopped between the hop and now: `stopLoading` already answered the inner handler.
        guard !withLock({ isStopped }) else { return }
        client?.urlProtocol(self, didReceive: challenge)
    }

    /// Answers the parked inner handler, once. Safe from any thread: the handler is taken under
    /// the lock and called outside it, and `URLSession` accepts completion handlers on any thread.
    private func resolveChallenge(_ disposition: URLSession.AuthChallengeDisposition, _ credential: URLCredential?) {
        let handler: ((URLSession.AuthChallengeDisposition, URLCredential?) -> Void)? = withLock {
            defer { pendingChallenge = nil }
            return pendingChallenge
        }
        handler?(disposition, credential)
    }

    func use(_ credential: URLCredential, for challenge: URLAuthenticationChallenge) {
        resolveChallenge(.useCredential, credential)
    }

    func continueWithoutCredential(for challenge: URLAuthenticationChallenge) {
        resolveChallenge(.useCredential, nil)
    }

    func cancel(_ challenge: URLAuthenticationChallenge) {
        resolveChallenge(.cancelAuthenticationChallenge, nil)
    }

    func performDefaultHandling(for challenge: URLAuthenticationChallenge) {
        resolveChallenge(.performDefaultHandling, nil)
    }

    func rejectProtectionSpaceAndContinue(with challenge: URLAuthenticationChallenge) {
        resolveChallenge(.rejectProtectionSpace, nil)
    }
}
