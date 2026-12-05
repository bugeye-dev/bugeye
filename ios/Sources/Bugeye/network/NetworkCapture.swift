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

    private func withLock<T>(_ body: () -> T) -> T {
        lock.lock()
        defer { lock.unlock() }
        return body()
    }

    // MARK: - URLProtocol

    override class func canInit(with request: URLRequest) -> Bool {
        guard URLProtocol.property(forKey: handledKey, in: request) == nil,
              let scheme = request.url?.scheme?.lowercased() else { return false }
        return scheme == "http" || scheme == "https"
    }

    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        guard let mutableRequest = (request as NSURLRequest).mutableCopy() as? NSMutableURLRequest else {
            client?.urlProtocol(self, didFailWithError: URLError(.unknown))
            return
        }
        let bodyState = Self.extractBody(from: request, substitutingInto: mutableRequest)
        var transaction = HttpExchange(request: request, requestBody: bodyState)
        let rule = MockBook.shared.firstMatch(method: transaction.method, url: transaction.url)
        if let rule {
            transaction.mockRuleName = rule.name
            transaction.mockRuleId = rule.id
            transaction.injectedLatencyMs = rule.latencyMs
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
        if rule.latencyMs > 0 {
            DispatchQueue.global().asyncAfter(deadline: .now() + .milliseconds(rule.latencyMs), execute: work)
        } else {
            DispatchQueue.global().async(execute: work)
        }
    }

    override func stopLoading() {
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
    private func lockedResponseBodyState() -> PayloadState {
        if totalBytes == 0 { return .absent }
        if totalBytes > Self.bodyCap { return .tooLarge(bytes: totalBytes) }
        return .captured(text: String(decoding: accumulated, as: UTF8.self), bytes: totalBytes)
    }

    private static func elapsedMs(since start: Date) -> Int {
        max(0, Int(Date().timeIntervalSince(start) * 1000))
    }

    // MARK: - Mock rules

    private func apply(rule: MockRule, request: NSMutableURLRequest) {
        guard !withLock({ isStopped }) else { return }
        switch rule.action {
        case .fail:
            let message = rule.failureMessage?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            // Still a URLError, so the app's error handling takes the same path as a real drop.
            let error = message.isEmpty
                ? URLError(.networkConnectionLost)
                : URLError(.networkConnectionLost, userInfo: [NSLocalizedDescriptionKey: message])
            let finished = completeRecord { transaction in
                transaction.state = .failed
                transaction.durationMs = Self.elapsedMs(since: transaction.startedAt)
                transaction.errorDescription = "Mocked failure (\(rule.name))" + (message.isEmpty ? "" : ": \(message)")
            }
            if finished != nil {
                client?.urlProtocol(self, didFailWithError: error)
            }
        case .mock(let statusCode, let contentType, let body):
            serveMock(statusCode: statusCode, contentType: contentType, body: body)
        case .passthrough:
            passThrough(request)
        }
    }

    private func serveMock(statusCode: Int, contentType: String, body: String) {
        guard let url = request.url,
              let response = HTTPURLResponse(url: url,
                                             statusCode: statusCode,
                                             httpVersion: "HTTP/1.1",
                                             headerFields: ["Content-Type": contentType]) else {
            let error = URLError(.badServerResponse)
            if completeRecord({ $0.state = .failed; $0.errorDescription = error.localizedDescription }) != nil {
                client?.urlProtocol(self, didFailWithError: error)
            }
            return
        }
        let bodyData = Data(body.utf8)
        let finished = completeRecord { transaction in
            transaction.state = .completed
            transaction.statusCode = statusCode
            transaction.responseHeaders = ["Content-Type": contentType]
            transaction.responseBody = body.isEmpty ? .absent : .captured(text: body, bytes: bodyData.count)
            transaction.responseBytes = bodyData.count
            transaction.durationMs = Self.elapsedMs(since: transaction.startedAt)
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
        if let body = request.httpBody, !body.isEmpty {
            return bodyState(from: body)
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
        return bodyState(from: data)
    }

    private static func bodyState(from data: Data) -> PayloadState {
        guard data.count <= bodyCap else { return .tooLarge(bytes: data.count) }
        let text = String(decoding: data, as: UTF8.self)
        return .captured(text: text, bytes: data.count)
    }
}

// MARK: - Inner session delegate — streams to the client while keeping a capped copy

extension NetworkCapture: URLSessionDataDelegate {
    func urlSession(_ session: URLSession,
                    dataTask: URLSessionDataTask,
                    didReceive response: URLResponse,
                    completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
        if let http = response as? HTTPURLResponse {
            var headers: [String: String] = [:]
            for (key, value) in http.allHeaderFields {
                headers["\(key)"] = "\(value)"
            }
            updateRecord { transaction in
                transaction.statusCode = http.statusCode
                transaction.responseHeaders = headers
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
            transaction.responseBody = self.lockedResponseBodyState()   // lock held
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
        var headers: [String: String] = [:]
        for (key, value) in response.allHeaderFields {
            headers["\(key)"] = "\(value)"
        }
        hop.responseHeaders = headers
        hop.durationMs = Self.elapsedMs(since: current.startedAt)
        hop.mockRuleName = current.mockRuleName
        hop.mockRuleId = current.mockRuleId
        hop.mockReachedNetwork = current.mockReachedNetwork
        TrafficLog.shared.insert(hop)
    }
}
