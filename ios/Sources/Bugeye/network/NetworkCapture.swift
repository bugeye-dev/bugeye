import Foundation

final class NetworkCapture: URLProtocol {
    private static let handledKey = "dev.bugeye.handled"
    // Each redirect leg is a new load, so this tells the next one which exchange became a hop.
    private static let redirectedFromKey = "dev.bugeye.redirectedFrom"
    // Chunked responses report Content-Length -1, so bound what we keep.
    static let bodyCap = 1_048_576
    // A 3xx sent as the app follows can leak into its response, so give a busy delegate time to answer.
    static let redirectGrace: TimeInterval = 1

    private struct PendingRedirect {
        let request: URLRequest
        let response: HTTPURLResponse
        var body = Data()
        var error: Error?
    }

    private let lock = NSLock()
    private var innerSession: URLSession?
    private var innerTask: URLSessionDataTask?
    private var record: HttpExchange?
    private var accumulated = Data()
    private var totalBytes = 0
    private var isStopped = false
    private var keepsResponseBytes = true
    // A second terminal callback to `client` is undefined behaviour.
    private var isFinalized = false
    private var clientThread: Thread?
    private var clientModes = [RunLoop.Mode.default.rawValue]
    private var pendingChallenge: ((URLSession.AuthChallengeDisposition, URLCredential?) -> Void)?
    private var pendingRedirect: PendingRedirect?

    private func withLock<T>(_ body: () -> T) -> T {
        lock.lock()
        defer { lock.unlock() }
        return body()
    }

    // MARK: - URLProtocol

    override class func canInit(with request: URLRequest) -> Bool {
        guard URLProtocol.property(forKey: handledKey, in: request) == nil,
            let scheme = request.url?.scheme?.lowercased()
        else { return false }
        guard scheme == "http" || scheme == "https" else { return false }
        // CFNetwork sends a WebSocket handshake as http(s) with an upgrade header.
        let upgrade = request.value(forHTTPHeaderField: "Upgrade")?.trimmingCharacters(in: .whitespaces)
        return upgrade?.caseInsensitiveCompare("websocket") != .orderedSame
    }

    override class func canInit(with task: URLSessionTask) -> Bool {
        // An upload sent through a protocol loses its progress and can't resend its body for an auth retry.
        if task is URLSessionWebSocketTask || task is URLSessionUploadTask { return false }
        guard let request = task.currentRequest ?? task.originalRequest else { return false }
        return canInit(with: request)
    }

    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        // A bare GCD worker has no run loop for the relay hop, so use main.
        let mode = RunLoop.current.currentMode?.rawValue
        let thread: Thread? = mode == nil ? nil : Thread.current
        withLock {
            clientThread = thread; clientModes = [mode ?? RunLoop.Mode.default.rawValue]
        }
        guard let mutableRequest = (request as NSURLRequest).mutableCopy() as? NSMutableURLRequest else {
            client?.urlProtocol(self, didFailWithError: URLError(.unknown))
            return
        }
        let previous = (URLProtocol.property(forKey: Self.redirectedFromKey, in: request) as? String)
            .flatMap(UUID.init(uuidString:))
        // A data task still holds the body it was made with; a redirect leg may carry another.
        let taskBody = previous == nil ? task?.originalRequest?.httpBody : nil
        let bodyState = Self.extractBody(from: request, taskBody: taskBody, substitutingInto: mutableRequest)
        var transaction = HttpExchange(request: request, requestBody: bodyState)
        // Rules match only the request the app made, as on Android, never a redirect leg.
        var rule: MockRule?
        if previous == nil {
            rule = MockBook.shared.firstMatch(
                method: transaction.method, url: transaction.url, headers: transaction.requestHeaders)
        }
        if let rule, rule.marksTheCall {
            transaction.mockRuleName = rule.name
            transaction.mockRuleId = rule.id
            transaction.injectedLatencyMs = rule.delayMs
            if case .passthrough = rule.action { transaction.mockReachedNetwork = true }
        }
        withLock { record = transaction }
        if let previous {
            TrafficLog.shared.markRedirectHop(previous)
        }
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

    private func updateRecord(_ mutate: (inout HttpExchange) -> Void) {
        withLock {
            guard var transaction = record else { return }
            mutate(&transaction)
            record = transaction
        }
    }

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

    /// Call with `lock` held.
    private func lockedResponseBodyState(contentType: String?, contentEncoding: String?) -> PayloadState {
        Self.payloadState(
            of: accumulated, totalBytes: totalBytes, contentType: contentType,
            contentEncoding: contentEncoding)
    }

    // MARK: - Body classification

    enum BodyKind: Equatable {
        case text
        case sniff
    }

    static func bodyKind(contentType: String?) -> BodyKind {
        guard let essence = contentType?.split(separator: ";").first?.trimmingCharacters(in: .whitespaces).lowercased(),
            !essence.isEmpty
        else { return .sniff }
        let parts = essence.split(separator: "/", maxSplits: 1).map(String.init)
        let type = parts.first ?? ""
        let subtype = parts.count > 1 ? parts[1] : ""
        if type == "text" || subtype == "x-www-form-urlencoded" { return .text }
        let textMarkers = ["json", "xml", "javascript", "graphql", "ndjson", "event-stream", "jwt"]
        return textMarkers.contains { subtype.contains($0) } ? .text : .sniff
    }

    static let sniffLength = 8_192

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

    // URLSession strips gzip, deflate and br but leaves the header, so check the magic number.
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

    static func payloadState(
        of data: Data, totalBytes: Int, contentType: String?,
        contentEncoding: String? = nil
    ) -> PayloadState {
        if totalBytes == 0 { return .absent }
        let base64 = totalBytes <= bodyCap ? data.base64EncodedString() : nil
        if let name = remainingEncoding(header: contentEncoding, data: data) {
            return .binary(bytes: totalBytes, base64: base64, reason: "encoded: \(name)")
        }
        if bodyKind(contentType: contentType) != .text, let media = notKeptMedia(contentType: contentType) {
            return .binary(bytes: totalBytes, base64: nil, reason: "not kept: \(media)")
        }
        let isText = bodyKind(contentType: contentType) == .text || looksLikeText(data)
        if !isText { return .binary(bytes: totalBytes, base64: base64) }
        if totalBytes > bodyCap { return .tooLarge(bytes: totalBytes) }
        return .captured(text: String(decoding: data, as: UTF8.self), bytes: totalBytes)
    }

    /// Images, video and audio are most of an app's bytes and unreadable here, so only their size is kept.
    static func notKeptMedia(contentType: String?) -> String? {
        guard
            let essence = contentType?.split(separator: ";").first?.trimmingCharacters(in: .whitespaces).lowercased(),
            let slash = essence.firstIndex(of: "/"), ["image", "video", "audio"].contains(essence[..<slash]),
            essence.index(after: slash) < essence.endIndex
        else { return nil }
        return essence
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
            // Still a URLError, so the app's error handling matches a real drop.
            let error = failure.urlError(message: message)
            let finished = completeRecord { transaction in
                transaction.state = .failed
                transaction.durationMs = Self.elapsedMs(since: transaction.startedAt)
                transaction.errorDescription = "Mocked failure (\(rule.name))" + (message.isEmpty ? "" : ": \(message)")
            }
            if finished != nil {
                relay { $0.urlProtocol($1, didFailWithError: error) }
            }
        case .respond(let statusCode, let headers, let body, let encoding):
            serveMock(statusCode: statusCode, headers: headers, body: body, encoding: encoding)
        case .passthrough:
            passThrough(request)
        }
    }

    private func serveMock(statusCode: Int, headers: [MockHeader], body: String, encoding: MockBodyEncoding) {
        var fields: [String: String] = [:]
        for header in headers {
            if let existing = fields.first(where: { $0.key.caseInsensitiveCompare(header.name) == .orderedSame }) {
                fields[existing.key] = existing.value + ", " + header.value
            } else {
                fields[header.name] = header.value
            }
        }
        guard let url = request.url,
            let response = HTTPURLResponse(
                url: url,
                statusCode: statusCode,
                httpVersion: "HTTP/1.1",
                headerFields: fields)
        else {
            let error = URLError(.badServerResponse)
            if completeRecord({
                $0.state = .failed; $0.errorDescription = error.localizedDescription
            }) != nil {
                relay { $0.urlProtocol($1, didFailWithError: error) }
            }
            return
        }
        let bodyData: Data
        if encoding == .base64 {
            bodyData = Data(base64Encoded: body, options: .ignoreUnknownCharacters) ?? Data()
        } else {
            bodyData = Data(body.utf8)
        }
        let bodyState = Self.payloadState(
            of: bodyData.prefix(Self.bodyCap), totalBytes: bodyData.count,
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
        relay { client, capture in
            client.urlProtocol(capture, didReceive: response, cacheStoragePolicy: .notAllowed)
            if !bodyData.isEmpty {
                client.urlProtocol(capture, didLoad: bodyData)
            }
            client.urlProtocolDidFinishLoading(capture)
        }
    }

    // MARK: - Pass-through

    private func passThrough(_ mutableRequest: NSMutableURLRequest) {
        URLProtocol.setProperty(true, forKey: Self.handledKey, in: mutableRequest)
        let configuration = URLSessionConfiguration.default
        configuration.timeoutIntervalForRequest = 30
        // No custom protocolClasses on the inner session, so it can't re-enter this protocol.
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

    // CFNetwork hands `httpBody` over as a stream with a Content-Length, so small ones are read and put back.
    static func extractBody(
        from request: URLRequest, taskBody: Data? = nil, substitutingInto inner: NSMutableURLRequest
    ) -> PayloadState {
        let contentType = request.value(forHTTPHeaderField: "Content-Type")
        if let body = request.httpBody, !body.isEmpty {
            return bodyState(from: body, contentType: contentType)
        }
        guard let stream = request.httpBodyStream else { return .absent }
        let length = request.value(forHTTPHeaderField: "Content-Length")
            .flatMap { Int($0.trimmingCharacters(in: .whitespaces)) }
        if let taskBody, !taskBody.isEmpty, taskBody.count == length {
            inner.httpBody = taskBody
            return bodyState(from: taskBody, contentType: contentType)
        }
        // An unknown or large size is an upload or a live stream, so it goes out untouched.
        guard let length, (0...bodyCap).contains(length) else { return .notReadable(reason: "streamed body") }
        let data = read(stream, upTo: length)
        inner.httpBodyStream = nil
        inner.httpBody = data
        return data.isEmpty ? .absent : bodyState(from: data, contentType: contentType)
    }

    // Blocking reads, so a writer that is slow to fill a bound stream pair is waited for, not cut short.
    private static func read(_ stream: InputStream, upTo length: Int) -> Data {
        var data = Data()
        stream.open()
        defer { stream.close() }
        var buffer = [UInt8](repeating: 0, count: 65_536)
        while data.count < length {
            let read = stream.read(&buffer, maxLength: min(buffer.count, length - data.count))
            if read <= 0 { break }
            data.append(buffer, count: read)
        }
        return data
    }

    private static func bodyState(from data: Data, contentType: String?) -> PayloadState {
        payloadState(of: data.prefix(bodyCap), totalBytes: data.count, contentType: contentType)
    }
}

// MARK: - Inner session delegate

extension NetworkCapture: URLSessionDataDelegate {
    func urlSession(
        _ session: URLSession,
        dataTask: URLSessionDataTask,
        didReceive response: URLResponse,
        completionHandler: @escaping (URLSession.ResponseDisposition) -> Void
    ) {
        if let http = response as? HTTPURLResponse {
            let headers = HeaderPair.pairs(fromResponseFields: http.allHeaderFields)
            let keeps = Self.notKeptMedia(contentType: http.value(forHTTPHeaderField: "Content-Type")) == nil
            withLock { keepsResponseBytes = keeps }
            updateRecord { transaction in
                transaction.statusCode = http.statusCode
                transaction.responseHeaders = headers
                transaction.timeToHeadersMs =
                    transaction.timeToHeadersMs ?? Self.elapsedMs(since: transaction.startedAt)
            }
        }
        if withLock({ pendingRedirect == nil && !isStopped }) {
            relay { $0.urlProtocol($1, didReceive: response, cacheStoragePolicy: .notAllowed) }
        }
        completionHandler(.allow)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        let relay: Bool = withLock {
            totalBytes += data.count
            let remaining = Self.bodyCap - accumulated.count
            if keepsResponseBytes, remaining > 0 {
                accumulated.append(data.prefix(remaining))
            }
            if let held = pendingRedirect?.body.count, held < Self.bodyCap {
                pendingRedirect?.body.append(data.prefix(Self.bodyCap - held))
            }
            return pendingRedirect == nil && !isStopped
        }
        // Capture must never alter real traffic.
        if relay {
            self.relay { $0.urlProtocol($1, didLoad: data) }
        }
    }

    // The app's session decides, so read the 3xx here in case it refuses the redirect.
    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest,
        completionHandler: @escaping (URLRequest?) -> Void
    ) {
        guard let next = (request as NSURLRequest).mutableCopy() as? NSMutableURLRequest else {
            completionHandler(request)
            return
        }
        URLProtocol.removeProperty(forKey: Self.handledKey, in: next)
        let headers = HeaderPair.pairs(fromResponseFields: response.allHeaderFields)
        withLock {
            if let id = record?.id {
                URLProtocol.setProperty(id.uuidString, forKey: Self.redirectedFromKey, in: next)
            }
            pendingRedirect = PendingRedirect(request: next as URLRequest, response: response)
        }
        updateRecord { transaction in
            transaction.statusCode = response.statusCode
            transaction.responseHeaders = headers
            transaction.timeToHeadersMs = Self.elapsedMs(since: transaction.startedAt)
        }
        completionHandler(nil)
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        withLock {
            if innerSession === session { innerSession = nil }
            innerTask = nil
        }
        session.finishTasksAndInvalidate()

        let (stoppedByLoader, redirected): (Bool, Bool) = withLock {
            pendingRedirect?.error = error
            return (isStopped, pendingRedirect != nil)
        }
        if redirected && !stoppedByLoader {
            let target = withLock { Self.relayTarget(clientThread: clientThread, clientModes: clientModes) }
            perform(
                #selector(reportRedirect(_:)), on: target.thread, with: target.modes, waitUntilDone: false,
                modes: target.modes)
            return
        }
        let updated = finishRecord(error: error, cancelled: stoppedByLoader)
        // After `stopLoading` the client must not be messaged.
        guard !stoppedByLoader, updated != nil else { return }
        relay { client, capture in
            if let error {
                client.urlProtocol(capture, didFailWithError: error)
            } else {
                client.urlProtocolDidFinishLoading(capture)
            }
        }
    }

    // URLSession answers auth challenges itself, so a retried 401 or 407 only shows in the metrics.
    func urlSession(_ session: URLSession, task: URLSessionTask, didFinishCollecting metrics: URLSessionTaskMetrics) {
        let legs = metrics.transactionMetrics.filter { $0.resourceFetchType == .networkLoad }
        let retried = legs.dropLast().filter {
            [401, 407].contains(($0.response as? HTTPURLResponse)?.statusCode ?? 0)
        }
        guard !retried.isEmpty, let call = withLock({ record }) else { return }
        var start = call.startedAt
        let hops = retried.enumerated().map { index, leg -> HttpExchange in
            let response = leg.response as? HTTPURLResponse
            let end = max(leg.responseEndDate ?? start, start)
            var hop = HttpExchange(request: request, requestBody: call.requestBody, startedAt: start)
            hop.requestHeaders = call.requestHeaders
            hop.statusCode = response?.statusCode
            hop.responseHeaders = HeaderPair.pairs(fromResponseFields: response?.allHeaderFields ?? [:])
            hop.responseBody = .notReadable(reason: "dropped by URLSession")
            hop.durationMs = Int(end.timeIntervalSince(start) * 1000)
            hop.timeToHeadersMs = leg.responseStartDate.map { max(0, Int($0.timeIntervalSince(start) * 1000)) }
                .map { min($0, hop.durationMs ?? $0) }
            hop.state = .completed
            hop.isRedirectHop = true
            // Only the request the app made carries its mock rule.
            if index == 0 {
                hop.mockRuleName = call.mockRuleName
                hop.mockRuleId = call.mockRuleId
                hop.mockReachedNetwork = call.mockReachedNetwork
                hop.injectedLatencyMs = call.injectedLatencyMs
            }
            start = end
            return hop
        }
        updateRecord { transaction in
            transaction.startedAt = start
            transaction.mockRuleName = nil
            transaction.mockRuleId = nil
            transaction.mockReachedNetwork = false
            transaction.injectedLatencyMs = 0
            transaction.timeToHeadersMs = legs.last?.responseStartDate.map {
                max(0, Int($0.timeIntervalSince(start) * 1000))
            }
        }
        TrafficLog.shared.insert(hops, before: call.id)
    }

    @objc private func reportRedirect(_ modes: [String]) {
        let (pending, stopped) = withLock { (pendingRedirect, isStopped) }
        guard let pending else { return }
        // Recorded first, so the next leg always starts after this one ends.
        let updated = finishRecord(error: pending.error, cancelled: stopped)
        guard !stopped, updated != nil else { return }
        client?.urlProtocol(self, wasRedirectedTo: pending.request, redirectResponse: pending.response)
        perform(
            #selector(deliverRefusedRedirect), with: nil, afterDelay: Self.redirectGrace,
            inModes: modes.map { RunLoop.Mode($0) })
    }

    // Not stopped by now, so the app's session kept the 3xx or is still deciding.
    @objc private func deliverRefusedRedirect() {
        let (pending, stopped) = withLock { (pendingRedirect, isStopped) }
        guard let pending, !stopped else { return }
        client?.urlProtocol(self, didReceive: pending.response, cacheStoragePolicy: .notAllowed)
        if !pending.body.isEmpty {
            client?.urlProtocol(self, didLoad: pending.body)
        }
        if let error = pending.error {
            client?.urlProtocol(self, didFailWithError: error)
        } else {
            client?.urlProtocolDidFinishLoading(self)
        }
    }

    @discardableResult
    private func finishRecord(error: Error?, cancelled: Bool) -> HttpExchange? {
        let updated = completeRecord { transaction in
            transaction.durationMs = Self.elapsedMs(since: transaction.startedAt)
            transaction.responseBytes = self.totalBytes
            transaction.responseBody = self.lockedResponseBodyState(
                contentType: transaction.responseHeader("Content-Type"),
                contentEncoding: transaction.responseHeader("Content-Encoding"))
            if cancelled {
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
        return updated
    }
}

// MARK: - Authentication challenges
// Servers challenge the inner session, so park its handler and relay to the app's session.

extension NetworkCapture: URLAuthenticationChallengeSender {
    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        didReceive challenge: URLAuthenticationChallenge,
        completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void
    ) {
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
        superseded?(.cancelAuthenticationChallenge, nil)
        // Rebuilt with our sender and no failureResponse or error, or the load hangs (iOS 26 simulator).
        let forwarded = URLAuthenticationChallenge(
            protectionSpace: challenge.protectionSpace,
            proposedCredential: challenge.proposedCredential,
            previousFailureCount: challenge.previousFailureCount,
            failureResponse: nil,
            error: nil,
            sender: self)
        perform(
            #selector(deliverChallenge(_:)), on: target.thread, with: forwarded, waitUntilDone: false,
            modes: target.modes)
    }

    /// Same thread as `startLoading`, or main when there is no live run loop.
    static func relayTarget(clientThread: Thread?, clientModes: [String]) -> (thread: Thread, modes: [String]) {
        if let clientThread, clientThread.isExecuting, !clientThread.isFinished {
            return (clientThread, clientModes)
        }
        return (Thread.main, [RunLoop.Mode.default.rawValue, RunLoop.Mode.tracking.rawValue])
    }

    private final class ClientCall: NSObject {
        let send: (URLProtocolClient, URLProtocol) -> Void
        init(_ send: @escaping (URLProtocolClient, URLProtocol) -> Void) { self.send = send }
    }

    /// Calls `client` on the loading thread, in order, and never once the loader has stopped us.
    private func relay(_ send: @escaping (URLProtocolClient, URLProtocol) -> Void) {
        let target = withLock { Self.relayTarget(clientThread: clientThread, clientModes: clientModes) }
        perform(
            #selector(deliver(_:)), on: target.thread, with: ClientCall(send), waitUntilDone: false,
            modes: target.modes)
    }

    @objc private func deliver(_ call: ClientCall) {
        guard !withLock({ isStopped }), let client else { return }
        call.send(client, self)
    }

    @objc private func deliverChallenge(_ challenge: URLAuthenticationChallenge) {
        guard !withLock({ isStopped }) else { return }
        client?.urlProtocol(self, didReceive: challenge)
    }

    /// Safe from any thread, the handler is taken under the lock and called outside it.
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
