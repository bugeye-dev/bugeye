import Foundation
import Network

/// A small HTTP/1.1 server on `NWListener`: one request per connection, closed after the reply.
final class BridgeServer {
    typealias Handler = (BridgeRequest, @escaping (BridgeResponse) -> Void) -> Void

    enum State: Equatable {
        case stopped
        case running(port: UInt16)
        /// Not ready yet, such as local network access not allowed.
        case waiting(String)
        case failed(String)
    }

    static let defaultPorts: [UInt16] = Array(47831...47840)
    static let serviceType = "_bugeye._tcp"

    private let queue: DispatchQueue
    private let loopbackOnly: Bool
    private let txt: [String: String]
    private let handler: Handler
    private let onState: (State) -> Void
    private var listener: NWListener?
    private var connections: [ObjectIdentifier: BridgeConnection] = [:]
    private var generation = 0

    /// `loopbackOnly` binds 127.0.0.1; otherwise the server listens on the network and advertises Bonjour.
    init(
        loopbackOnly: Bool, txt: [String: String] = [:],
        queue: DispatchQueue = DispatchQueue(label: "dev.bugeye.bridge", qos: .utility),
        onState: @escaping (State) -> Void, handler: @escaping Handler
    ) {
        self.loopbackOnly = loopbackOnly
        self.txt = txt
        self.queue = queue
        self.onState = onState
        self.handler = handler
    }

    /// Tries each port in turn and settles on the first that binds.
    func start(ports: [UInt16] = BridgeServer.defaultPorts) {
        queue.async { [self] in
            stopOnQueue()
            generation += 1
            bind(ports[...], generation)
        }
    }

    func stop() {
        queue.async { [self] in
            generation += 1
            stopOnQueue()
            onState(.stopped)
        }
    }

    private func stopOnQueue() {
        listener?.cancel()
        listener = nil
        for connection in connections.values { connection.cancel() }
        connections = [:]
    }

    private func bind(_ ports: ArraySlice<UInt16>, _ attempt: Int) {
        guard let port = ports.first else {
            onState(.failed("No free port between \(Self.defaultPorts.first ?? 0) and \(Self.defaultPorts.last ?? 0)."))
            return
        }
        let candidate: NWListener
        do {
            let parameters = NWParameters.tcp
            let endpointPort = NWEndpoint.Port(rawValue: port) ?? .any
            if loopbackOnly {
                parameters.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: endpointPort)
                candidate = try NWListener(using: parameters)
            } else {
                // Wi-Fi only: not over USB, a VPN or a cellular hotspot.
                parameters.requiredInterfaceType = .wifi
                candidate = try NWListener(using: parameters, on: endpointPort)
                candidate.service = NWListener.Service(
                    type: Self.serviceType, txtRecord: NWTXTRecord(txt))
            }
        } catch {
            bind(ports.dropFirst(), attempt)
            return
        }
        candidate.newConnectionHandler = { [weak self] connection in self?.accept(connection) }
        candidate.stateUpdateHandler = { [weak self, weak candidate] state in
            guard let self, let candidate, self.generation == attempt, self.listener === candidate else { return }
            switch state {
            case .ready:
                self.onState(.running(port: candidate.port?.rawValue ?? port))
            case .waiting(let error):
                self.onState(.waiting(Self.describe(error)))
            case .failed:
                candidate.cancel()
                self.listener = nil
                self.bind(ports.dropFirst(), attempt)
            default: break
            }
        }
        listener = candidate
        candidate.start(queue: queue)
    }

    private static func describe(_ error: NWError) -> String {
        if case .dns(let code) = error, code == DNSServiceErrorType(kDNSServiceErr_PolicyDenied) {
            return "Local network access is off for this app."
        }
        return error.localizedDescription
    }

    private func accept(_ nw: NWConnection) {
        guard connections.count < BridgeLimits.maxConnections else {
            nw.start(queue: queue)
            let reply = BridgeResponse.error(429, "too_many_clients", "Too many clients are connected.")
            nw.send(content: reply.serialized(), completion: .contentProcessed { _ in nw.cancel() })
            return
        }
        let connection = BridgeConnection(nw, queue: queue, handler: handler)
        let id = ObjectIdentifier(connection)
        connections[id] = connection
        connection.onFinish = { [weak self] in self?.connections[id] = nil }
        connection.start()
    }
}

private final class BridgeConnection {
    private let nw: NWConnection
    private let queue: DispatchQueue
    private let handler: BridgeServer.Handler
    private var parser = BridgeRequestParser()
    private var timeout: DispatchWorkItem?
    private var finished = false
    var onFinish: (() -> Void)?

    init(_ nw: NWConnection, queue: DispatchQueue, handler: @escaping BridgeServer.Handler) {
        self.nw = nw
        self.queue = queue
        self.handler = handler
    }

    func start() {
        nw.stateUpdateHandler = { [weak self] state in
            if case .failed = state { self?.close() }
        }
        let work = DispatchWorkItem { [weak self] in
            self?.reply(.error(408, "bad_request", "The request took too long."))
        }
        timeout = work
        queue.asyncAfter(deadline: .now() + BridgeLimits.requestSeconds, execute: work)
        nw.start(queue: queue)
        receive()
    }

    func cancel() { close() }

    private func receive() {
        nw.receive(minimumIncompleteLength: 1, maximumLength: 16 * 1024) { [weak self] data, _, isComplete, error in
            guard let self, !self.finished else { return }
            if let data, !data.isEmpty {
                do {
                    switch try self.parser.feed(data) {
                    case .needMore: break
                    case .sendContinue:
                        self.nw.send(content: Data("HTTP/1.1 100 Continue\r\n\r\n".utf8), completion: .idempotent)
                    case .done(let request):
                        self.dispatch(request)
                        return
                    }
                } catch let failure as BridgeRequestParser.Failure {
                    self.reply(failure.response)
                    return
                } catch {
                    self.close()
                    return
                }
            }
            if error != nil || isComplete {
                self.close()
            } else {
                self.receive()
            }
        }
    }

    private func dispatch(_ request: BridgeRequest) {
        timeout?.cancel()
        handler(request) { [weak self] response in
            self?.queue.async { self?.reply(response) }
        }
    }

    private func reply(_ response: BridgeResponse) {
        guard !finished else { return }
        finished = true
        timeout?.cancel()
        nw.send(content: response.serialized(), completion: .contentProcessed { [weak self] _ in self?.close() })
    }

    private func close() {
        finished = true
        timeout?.cancel()
        nw.cancel()
        let done = onFinish
        onFinish = nil
        done?()
    }
}
