import Foundation
import Network

/// A TCP listener on 127.0.0.1 for test servers. `start()` returns only once it accepts connections.
final class LoopbackListener {
    enum StartError: Error { case neverReady }

    private let queue: DispatchQueue
    private var listener: NWListener?
    private(set) var port: UInt16 = 0
    var onConnection: ((NWConnection) -> Void)?

    init(queue: DispatchQueue) { self.queue = queue }

    func start(attempts: Int = 3, timeout: TimeInterval = 20) throws {
        for _ in 0..<attempts {
            let parameters = NWParameters.tcp
            parameters.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: .any)
            let candidate = try NWListener(using: parameters)
            candidate.newConnectionHandler = { [weak self] in self?.onConnection?($0) }
            let settled = DispatchSemaphore(value: 0)
            let lock = NSLock()
            var isReady = false
            candidate.stateUpdateHandler = { state in
                switch state {
                case .ready:
                    lock.lock(); isReady = true; lock.unlock()
                    settled.signal()
                case .failed, .cancelled: settled.signal()
                default: break
                }
            }
            candidate.start(queue: queue)
            _ = settled.wait(timeout: .now() + timeout)
            lock.lock(); let up = isReady; lock.unlock()
            if up, let bound = candidate.port?.rawValue {
                listener = candidate
                port = bound
                return
            }
            candidate.cancel()
        }
        throw StartError.neverReady
    }

    func stop() { listener?.cancel() }
}
