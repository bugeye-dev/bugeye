import Foundation
import UIKit

/// What the service needs from the app, so tests can swap the pieces.
final class BridgeContext {
    var token: BridgeToken
    var approvals = BridgeApprovals()
    var clients = BridgeClients()
    var app: () -> SessionManifest.App = { SessionManifest.App.current() }
    var device: () -> SessionManifest.Device = { SessionManifest.Device.current() }
    var stores = BridgeStores.live
    var audit = BridgeAudit()
    /// Raises the on-device prompt for a client's first write. Main thread.
    var requestApproval: (String) -> Void = { _ in }
    var snapshot: () -> SessionSnapshot = { SessionSnapshot.current() }
    var port: () -> UInt16? = { nil }
    var isRunning: () -> Bool = { true }
    /// Called off the main thread for each authorised request.
    var clientSeen: (String) -> Void = { _ in }

    init(token: BridgeToken) { self.token = token }
}

/// Auth and routing for `/v1`. Answers go to `reply` from any thread.
final class BridgeService {
    static let unknownClient = "AI agent"

    let context: BridgeContext

    init(context: BridgeContext) { self.context = context }

    func handle(_ request: BridgeRequest, reply: @escaping (BridgeResponse) -> Void) {
        guard context.isRunning() else {
            return reply(.error(503, "bridge_off", "The AI bridge is off."))
        }
        // A browser page must never reach this, whatever token it might hold.
        if request.header("origin") != nil {
            return reply(.error(403, "forbidden_origin", "Requests with an Origin header are refused."))
        }
        guard let presented = Self.bearer(from: request), context.token.matches(presented) else {
            var response = BridgeResponse.error(401, "unauthorized", "Send the token as Authorization: Bearer <token>.")
            response.headers["WWW-Authenticate"] = "Bearer"
            return reply(response)
        }
        let client = Self.clientName(from: request)
        guard context.clients.touch(client) else {
            return reply(.error(429, "too_many_clients", "Five clients are already connected."))
        }
        context.clientSeen(client)
        DispatchQueue.main.async { self.route(request, client: client, reply: reply) }
    }

    static func bearer(from request: BridgeRequest) -> String? {
        guard let header = request.header("authorization") else { return nil }
        let parts = header.split(separator: " ", maxSplits: 1, omittingEmptySubsequences: true)
        guard parts.count == 2, parts[0].lowercased() == "bearer" else { return nil }
        return parts[1].trimmingCharacters(in: .whitespaces)
    }

    static func clientName(from request: BridgeRequest) -> String {
        let raw = request.header("x-bugeye-client") ?? ""
        let clean = String(
            String.UnicodeScalarView(raw.unicodeScalars.filter { !CharacterSet.controlCharacters.contains($0) })
        )
        .trimmingCharacters(in: .whitespaces)
        return clean.isEmpty ? unknownClient : String(clean.prefix(BridgeLimits.clientNameLength))
    }

    // MARK: Routes

    private func route(_ request: BridgeRequest, client: String, reply: @escaping (BridgeResponse) -> Void) {
        let parts = request.path.split(separator: "/", omittingEmptySubsequences: false).map(String.init)
        guard parts.count >= 2, parts[0].isEmpty, parts[1] == "v1" else { return reply(.notFound) }
        let rest = Array(parts.dropFirst(2))
        switch (request.method, rest) {
        case ("GET", ["info"]): reply(info())
        case ("GET", ["network"]): reply(networkList(request))
        case ("GET", let path) where path.count == 2 && path[0] == "network": reply(networkCall(id: path[1]))
        case ("GET", ["events"]): reply(eventList(request))
        case ("GET", ["crashes"]): reply(crashList(request))
        case ("GET", ["flags"]): reply(flagList())
        case ("GET", ["mocks"]): reply(mockList())
        case ("GET", ["session"]): session(reply)
        case ("GET", ["audit"]): reply(auditList())
        case ("PUT", let path) where path.count == 2 && path[0] == "flags":
            reply(setFlag(key: path[1], request: request, client: client))
        case ("POST", ["mocks"]): reply(addMock(request, client: client))
        case ("PATCH", let path) where path.count == 2 && path[0] == "mocks":
            reply(setMockEnabled(id: path[1], request: request, client: client))
        case ("DELETE", let path) where path.count == 2 && path[0] == "mocks":
            reply(deleteMock(id: path[1], client: client))
        default: reply(.notFound)
        }
    }

    private func info() -> BridgeResponse {
        let app = context.app()
        var body: [String: Any] = [
            "bridge": 1, "platform": "ios", "appId": app.id, "bugeyeVersion": Bugeye.version,
            "device": deviceObject(), "writesApproved": context.approvals.isApproved
        ]
        if let name = app.name { body["appName"] = name }
        if let version = app.version { body["appVersion"] = version }
        if let build = app.build { body["appBuild"] = build }
        if let port = context.port() { body["port"] = Int(port) }
        return .json(body)
    }

    private func deviceObject() -> [String: Any] {
        let device = context.device()
        return [
            "platform": device.platform, "osVersion": device.osVersion, "model": device.model,
            "name": DeviceNames.name(for: device.model)
        ]
    }
}
