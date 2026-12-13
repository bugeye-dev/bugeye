import Foundation
import Combine
import UIKit

/// Owns the bridge: the on/off choice, the server and its token. Main thread unless noted.
final class AIBridge: ObservableObject {
    static let shared: AIBridge = {
        let bridge = AIBridge()
        bridge.showPrompts()
        return bridge
    }()
    /// An agent counts as connected this long after its last request.
    static var connectedFor: TimeInterval = 30
    static let enabledKey = "aiBridge.enabled"

    enum Status: Equatable {
        case off
        case starting
        case running(port: UInt16)
        case waiting(String)
        case failed(String)
    }

    @Published private(set) var status: Status = .off
    @Published private(set) var isEnabled = false
    /// The client waiting for Allow or Don't allow.
    @Published private(set) var pendingApproval: String?
    /// Who is calling right now, for the "AI connected" chip.
    @Published private(set) var connectedClient: String?

    let context: BridgeContext
    var token: BridgeToken { context.token }
    var audit: BridgeAudit { context.audit }

    private let preferences: UserDefaults
    private let loopbackOnly: Bool
    var isLoopbackOnly: Bool { loopbackOnly }
    private var lastSeen = Date.distantPast
    private var promptWatch: AnyCancellable?
    private let ports: [UInt16]
    private let isAllowed: () -> Bool
    private var server: BridgeServer?
    private var service: BridgeService?
    private var foreground: NSObjectProtocol?
    private let portLock = NSLock()
    private var livePort: UInt16?
    private var running = false

    init(
        preferences: UserDefaults = BugeyeStorage.preferences,
        tokenFile: URL? = BugeyeStorage.fileURL("bridge-token"),
        auditFile: URL? = BugeyeStorage.fileURL("bridge-audit.json"),
        loopbackOnly: Bool = BuildEnvironment.current.isSimulator,
        ports: [UInt16] = BridgeServer.defaultPorts,
        isAllowed: @escaping () -> Bool = { BugeyeHub.isInstalled && BugeyeHub.isAllowedInThisBuild }
    ) {
        self.preferences = preferences
        self.loopbackOnly = loopbackOnly
        self.ports = ports
        self.isAllowed = isAllowed
        context = BridgeContext(token: BridgeToken(fileURL: tokenFile))
        context.audit = BridgeAudit(fileURL: auditFile)
        context.port = { [weak self] in self?.currentPort }
        context.isRunning = { [weak self] in self?.isServing ?? false }
        context.clientSeen = { [weak self] client in
            DispatchQueue.main.async { self?.noteClient(client) }
        }
        context.writesAllowed = { loopbackOnly }
        context.requestApproval = { [weak self] client in
            guard let self, self.pendingApproval == nil else { return }
            self.pendingApproval = client
        }
    }

    private var currentPort: UInt16? {
        portLock.lock()
        defer { portLock.unlock() }
        return livePort
    }

    private var isServing: Bool {
        portLock.lock()
        defer { portLock.unlock() }
        return running
    }

    /// The saved switch wins; until the tester flips it the config default decides.
    func startIfEnabled(configDefault: Bool) {
        let saved = preferences.object(forKey: Self.enabledKey) as? Bool
        if saved ?? configDefault { setEnabled(true, remember: false) }
    }

    func setEnabled(_ on: Bool) { setEnabled(on, remember: true) }

    private func setEnabled(_ on: Bool, remember: Bool) {
        if remember { preferences.set(on, forKey: Self.enabledKey) }
        guard on, isAllowed() else {
            stop()
            return
        }
        guard !isEnabled else { return }
        isEnabled = true
        _ = token.value
        launch()
        foreground = NotificationCenter.default.addObserver(
            forName: UIApplication.willEnterForegroundNotification, object: nil, queue: .main
        ) { [weak self] _ in self?.restartIfStalled() }
    }

    private func noteClient(_ client: String) {
        guard isEnabled else { return }
        lastSeen = Date()
        connectedClient = client
        DispatchQueue.main.asyncAfter(deadline: .now() + Self.connectedFor + 0.1) { [weak self] in
            guard let self, Date().timeIntervalSince(self.lastSeen) >= Self.connectedFor else { return }
            self.connectedClient = nil
        }
    }

    func revertAll() { audit.revertAll(in: context.stores) }

    /// Asks the tester on screen. Retries while the app has no window to show it in.
    private func showPrompts() {
        promptWatch = $pendingApproval.removeDuplicates().receive(on: DispatchQueue.main).sink { [weak self] client in
            guard let client else { return }
            self?.ask(client, attempts: 10)
        }
    }

    private func ask(_ client: String, attempts: Int) {
        guard pendingApproval == client else { return }
        let shown = BridgePrompt.present(client: client) { [weak self] allow in
            if self?.pendingApproval == client { self?.answerApproval(allow: allow) }
        }
        if !shown, attempts > 0 {
            DispatchQueue.main.asyncAfter(deadline: .now() + 1) { [weak self] in
                self?.ask(client, attempts: attempts - 1)
            }
        } else if !shown {
            answerApproval(allow: false)
        }
    }

    func answerApproval(allow: Bool) {
        guard let client = pendingApproval else { return }
        pendingApproval = nil
        if allow { context.approvals.approve() } else { context.approvals.deny() }
    }

    func regenerateToken() {
        token.regenerate()
        context.approvals.revokeAll()
        context.clients.clear()
        pendingApproval = nil
        connectedClient = nil
    }

    private func stop() {
        isEnabled = false
        if let foreground { NotificationCenter.default.removeObserver(foreground) }
        foreground = nil
        context.approvals.revokeAll()
        context.clients.clear()
        pendingApproval = nil
        connectedClient = nil
        server?.stop()
        server = nil
        setServing(nil)
        status = .off
    }

    private func launch() {
        let service = BridgeService(context: context)
        self.service = service
        status = .starting
        let server = BridgeServer(
            loopbackOnly: loopbackOnly, txt: Self.advertisement(),
            onState: { [weak self] state in DispatchQueue.main.async { self?.apply(state) } },
            handler: { request, reply in service.handle(request, reply: reply) })
        self.server = server
        server.start(ports: ports)
    }

    private func apply(_ state: BridgeServer.State) {
        guard isEnabled else { return }
        switch state {
        case .stopped: break
        case .running(let port):
            setServing(port)
            status = .running(port: port)
        case .waiting(let why):
            setServing(nil)
            status = .waiting(why)
        case .failed(let why):
            setServing(nil)
            status = .failed(why)
        }
    }

    // iOS may have closed the listener while the app was suspended.
    private func restartIfStalled() {
        guard isEnabled else { return }
        if case .running = status { return }
        server?.stop()
        launch()
    }

    private func setServing(_ port: UInt16?) {
        portLock.lock()
        livePort = port
        running = port != nil
        portLock.unlock()
    }

    private static func advertisement() -> [String: String] {
        let app = SessionManifest.App.current()
        return ["bridge": "1", "app": app.id]
    }
}
