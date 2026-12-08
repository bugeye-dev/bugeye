import XCTest
@testable import Bugeye

enum ExportFixtures {
    static let base = Date(timeIntervalSince1970: 1_796_000_000)

    static func exchange(
        _ method: String = "GET", url: String, headers: [String: String] = [:],
        body: PayloadState = .absent, at offset: TimeInterval = 0
    ) -> HttpExchange {
        var request = URLRequest(url: URL(string: url)!)
        request.httpMethod = method
        for (name, value) in headers { request.setValue(value, forHTTPHeaderField: name) }
        return HttpExchange(request: request, requestBody: body, startedAt: base.addingTimeInterval(offset))
    }

    static func completed(
        _ call: HttpExchange, status: Int = 200, headers: [String: String] = [:],
        body: PayloadState = .absent, ms: Int = 120
    ) -> HttpExchange {
        var call = call
        call.state = .completed
        call.statusCode = status
        call.responseHeaders = HeaderPair.pairs(from: headers)
        call.responseBody = body
        call.durationMs = ms
        return call
    }

    static func snapshot() -> SessionSnapshot {
        let login = completed(
            exchange(
                "POST", url: "https://api.example.test/v1/login?lang=en&token=abc123",
                headers: [
                    "Content-Type": "application/json", "Authorization": "Bearer live-secret",
                    "Cookie": "sid=s1; theme=dark"
                ],
                body: .captured(text: #"{"user":"ann","password":"hunter2"}"#, bytes: 35), at: 1),
            headers: [
                "Content-Type": "application/json; charset=utf-8", "Set-Cookie": "sid=s2; Path=/; HttpOnly; Secure"
            ],
            body: .captured(text: #"{"ok":true,"refreshToken":"r-1"}"#, bytes: 30), ms: 240)
        let image = completed(
            exchange(url: "https://cdn.example.test/logo.png", at: 2),
            headers: ["Content-Type": "image/png"],
            body: .binary(bytes: 4, base64: "iVBORw=="), ms: 80)
        var failed = exchange(url: "https://api.example.test/v1/feed", at: 3)
        failed.state = .failed
        failed.errorDescription = "The request timed out."
        failed.durationMs = 30_000
        var mocked = completed(
            exchange(url: "https://api.example.test/v1/config", at: 4),
            headers: ["Content-Type": "application/json"],
            body: .captured(text: "{}", bytes: 2), ms: 5)
        mocked.mockRuleName = "Empty config"
        mocked.mockRuleId = UUID()
        var hop = completed(
            exchange(url: "http://example.test/old", at: 5), status: 302,
            headers: ["Location": "https://example.test/new?api_key=k"], ms: 40)
        hop.isRedirectHop = true
        let pending = exchange(url: "https://api.example.test/v1/slow", at: 6)

        let events = [
            EventEntry(
                name: "checkout_started", timestamp: base.addingTimeInterval(1),
                properties: ["plan": "pro", "authToken": "t-1"],
                deliveries: [
                    EventDelivery(destination: "analytics"),
                    EventDelivery(
                        destination: "ads", status: .notSent, droppedKeys: ["plan"],
                        notes: ["consent off"])
                ]),
            EventEntry(name: "Home", category: "screen", timestamp: base, properties: [:], deliveries: [])
        ]
        let sdk = [
            EventEntry(
                name: "Tap", source: "mixpanel", timestamp: base.addingTimeInterval(2),
                properties: ["button": "buy"],
                meta: ["distinctId": "u-9", "uuid": "0F8D5A04-0000-4000-8000-000000000001", "isAutomatic": false])
        ]
        let crashes = [
            CrashEntry(
                kind: .handledError, type: "URLError", message: "offline", stackTrace: "frame 0",
                threadName: "main", timestamp: base.addingTimeInterval(3)),
            CrashEntry(
                kind: .breadcrumb, type: "Breadcrumb", message: "opened cart", stackTrace: nil,
                threadName: "main", timestamp: base)
        ]
        var visit = WebVisit(
            startedAt: base, requestedURL: "https://app.example.test/?token=zzz", authToken: "web-secret")
        visit.title = "Shop"
        visit.localStorage = [.init(operation: .set, key: "accessToken", value: "ls-secret", timestamp: base)]
        visit.navigations = [.init(url: "https://app.example.test/?token=zzz", phase: .finished, timestamp: base)]
        return SessionSnapshot(
            exchanges: [pending, hop, mocked, failed, image, login],
            events: events + sdk, crashes: crashes, webVisits: [visit],
            launchSamples: [
                SpecLaunchSample(metric: "coldStart", durationMs: 900, timestamp: base),
                SpecLaunchSample(metric: "fullyDrawn", durationMs: 1400, timestamp: base)
            ],
            flagOverrides: ["new_checkout": true],
            mockRules: [
                MockRule(
                    name: "Empty config", url: .init(value: "/v1/config"),
                    action: .respond(
                        status: 200, headers: [MockHeader(name: "Content-Type", value: "application/json")], body: "{}")
                )
            ],
            tools: tools())
    }

    /// Every kind the export reads, and an action it leaves out.
    static func tools() -> [ToolItem] {
        [
            ToolItem(
                id: "user-id", title: "User ID", section: "Account", kind: .info(secret: false, value: { "u_48213" })),
            ToolItem(
                id: "push-token", title: "Push token", section: "Account",
                kind: .info(secret: true, value: { "e3b0c44298fc1c14" })),
            ToolItem(
                id: "auth-token", title: "Session", section: "Account", kind: .info(secret: false, value: { "t-1" })),
            ToolItem(id: "region", title: "Region", section: "App", kind: .info(secret: false, value: { nil })),
            ToolItem(
                id: "env", title: "Environment", section: "App",
                kind: .choice(options: ["Production", "Staging"], note: nil, current: { "Staging" }, select: { _ in })),
            ToolItem(
                id: "logout", title: "Log out", section: "Account",
                kind: .action(confirm: nil, destructive: false, run: { nil })),
            ToolItem(
                id: "cart", title: "Cart", section: nil,
                kind: .sessionData(contentType: "application/json", data: { #"{"items":2,"accessToken":"a-1"}"# })),
            ToolItem(
                id: "draft", title: "Draft", section: nil, kind: .sessionData(contentType: "text/plain", data: { nil }))
        ]
    }
}

extension XCTestCase {
    func jsonObject(_ data: Data) throws -> [String: Any] {
        try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
    }
}
