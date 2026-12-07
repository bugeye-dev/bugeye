import Foundation
import UIKit

@testable import Bugeye

/// Fake data for the screenshots, matching the Android ones. Times are fixed so images never change between runs.
enum SnapshotFixtures {
    /// The Android sample's icon: a white planet and moon on blue, at 60 pt @3x.
    static func appIcon() -> UIImage {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 3
        return UIGraphicsImageRenderer(size: CGSize(width: 60, height: 60), format: format).image { context in
            let unit: CGFloat = 60 / 72
            UIColor(red: 0x33 / 255, green: 0x55 / 255, blue: 1, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: 0, width: 60, height: 60))
            UIColor.white.setFill()
            // The 108-unit adaptive layer, less its 18-unit bleed.
            func circle(_ x: CGFloat, _ y: CGFloat, _ r: CGFloat) {
                UIBezierPath(
                    ovalIn: CGRect(
                        x: (x - 18 - r) * unit, y: (y - 18 - r) * unit, width: 2 * r * unit, height: 2 * r * unit)
                )
                .fill()
            }
            circle(54, 54, 16)
            circle(73, 37, 5)
        }
    }

    /// 2026-12-04 09:41:00 UTC.
    static let base = Date(timeIntervalSince1970: 1_796_377_260)

    private static let host = "api.shopfront.example"
    private static let json = ["Content-Type": "application/json; charset=utf-8"]

    private static func at(_ secondsAgo: TimeInterval) -> Date { base.addingTimeInterval(-secondsAgo) }

    private static func captured(_ text: String) -> PayloadState {
        .captured(text: text, bytes: text.utf8.count)
    }

    private static func exchange(
        _ method: String, _ path: String, code: Int?, reason: String?, secondsAgo: TimeInterval, ms: Int?,
        requestHeaders: [String: String] = [:], requestBody: PayloadState = .absent,
        responseHeaders: [String: String] = SnapshotFixtures.json, responseBody: PayloadState = .absent,
        state: HttpExchange.State = .completed, error: String? = nil
    ) -> HttpExchange {
        var request = URLRequest(url: URL(string: "https://\(host)\(path)")!)
        request.httpMethod = method
        for (name, value) in requestHeaders { request.setValue(value, forHTTPHeaderField: name) }
        var call = HttpExchange(request: request, requestBody: requestBody, startedAt: at(secondsAgo))
        call.state = state
        call.statusCode = code
        call.reasonPhrase = reason
        call.responseHeaders = HeaderPair.pairs(from: responseHeaders)
        call.responseBody = responseBody
        call.durationMs = ms
        call.errorDescription = error
        return call
    }

    /// One call of each kind the list can show, oldest first.
    static func traffic() -> [HttpExchange] {
        var hop = exchange(
            "GET", "/v1/offers", code: 301, reason: "Moved Permanently", secondsAgo: 62, ms: 38,
            responseHeaders: ["Location": "https://\(host)/v2/offers"])
        hop.isRedirectHop = true
        return [
            hop,
            exchange(
                "GET", "/v1/orders/9921", code: 404, reason: "Not Found", secondsAgo: 48, ms: 77,
                responseBody: captured(#"{"error":"order_not_found"}"#)),
            exchange(
                "POST", "/v1/checkout", code: 500, reason: "Internal Server Error", secondsAgo: 33, ms: 1_208,
                requestBody: captured(#"{"cartId":"c-7","payment":"upi"}"#),
                responseBody: captured(#"{"error":"internal","requestId":"r-5521"}"#)),
            exchange(
                "GET", "/v1/recommendations", code: nil, reason: nil, secondsAgo: 9, ms: nil,
                responseHeaders: [:], state: .inFlight),
            exchange(
                "PUT", "/v1/profile/avatar", code: nil, reason: nil, secondsAgo: 4, ms: 10_000,
                responseHeaders: [:], state: .failed, error: "The request timed out."),
            exchange(
                "GET", "/v1/products?page=1&limit=20", code: 200, reason: "OK", secondsAgo: 2, ms: 142,
                responseBody: captured(
                    #"{"items":[{"id":"p-101","name":"Canvas tote","price":1299}],"total":48}"#))
        ]
    }

    /// A call with headers and a body worth reading.
    static func detailCall() -> HttpExchange {
        exchange(
            "POST", "/v1/checkout", code: 200, reason: "OK", secondsAgo: 12, ms: 418,
            requestHeaders: [
                "Content-Type": "application/json",
                "Authorization": "Bearer eyJhbGciOiJIUzI1NiJ9.e30.abc",
                "Accept-Language": "en-IN"
            ],
            requestBody: captured(
                #"{"cartId":"c-7","payment":{"method":"upi","vpa":"ann@bank"},"coupon":null,"gift":false}"#),
            responseHeaders: [
                "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store",
                "X-Request-Id": "r-5521"
            ],
            responseBody: captured(
                #"{"orderId":"o-9921","status":"confirmed","total":2598,"items":[{"id":"p-101","qty":2,"price":1299}],"eta":"2026-12-07"}"#
            ))
    }

    /// An order with several lines, for Find in body.
    static func orderCall() -> HttpExchange {
        exchange(
            "GET", "/v1/orders/9921", code: 200, reason: "OK", secondsAgo: 20, ms: 96,
            responseBody: captured(
                #"{"orderId":"o-9921","items":[{"id":"p-101","name":"Canvas tote","qty":2},"#
                    + #"{"id":"p-204","name":"Rain jacket","qty":1},{"id":"p-311","name":"Trail socks","qty":3}],"#
                    + #""total":4096}"#))
    }

    /// A response whose header names are longer than a line, as storage services send them.
    static func longHeadersCall() -> HttpExchange {
        exchange(
            "PUT", "/v1/uploads/avatar.png", code: 200, reason: "OK", secondsAgo: 20, ms: 212,
            responseHeaders: [
                "access-control-allow-credentials": "true",
                "x-amz-server-side-encryption-customer-algorithm": "AES256",
                "x-amz-server-side-encryption-customer-key-md5": "ZjQyNzFiYjU0ODQ2NmE4OQ==",
                "strict-transport-security": "max-age=31536000; includeSubDomains"
            ])
    }

    /// A JSON response cut off mid-way, so it no longer parses.
    static func invalidBodyCall() -> HttpExchange {
        exchange(
            "GET", "/v1/orders/9921", code: 200, reason: "OK", secondsAgo: 20, ms: 96,
            responseBody: captured(
                #"{"orderId":"o-9921","status":"confirmed","items":[{"id":"p-101","qty":2},{"id":"p-204","qty":"#))
    }

    /// A response with a delay, a failure that is switched off, and a pass-through.
    static func rules() -> [MockRule] {
        [
            MockRule(
                name: "Checkout succeeds", method: "POST",
                url: .init(type: .prefix, value: "https://\(host)/v1/checkout"),
                query: [MockCondition(name: "coupon", value: "WELCOME10")],
                headers: [MockCondition(name: "Accept-Language", value: "en-IN")],
                action: .respond(
                    status: 200, headers: [MockHeader(name: "Content-Type", value: "application/json")],
                    body: #"{"orderId":"o-9921","status":"confirmed"}"#),
                delayMs: 600),
            MockRule(
                name: "Offline profile", enabled: false, url: .init(type: .contains, value: "/v1/profile"),
                action: .fail(error: .timeout)),
            MockRule(
                name: "Watch recommendations", method: "GET", url: .init(type: .regex, value: "/v1/recommend.*"),
                action: .passthrough)
        ]
    }

    static func events() -> [EventEntry] {
        [
            EventEntry(
                name: "screen_view", category: "navigation", timestamp: at(300),
                properties: ["screen": "home", "tab": "for_you"]),
            EventEntry(
                name: "add_to_cart", category: "commerce", timestamp: at(120),
                properties: ["product_id": "p-101", "qty": 2, "price": 1299.0],
                deliveries: [EventDelivery(destination: "analytics")]),
            EventEntry(
                name: "purchase", category: "commerce", timestamp: at(30),
                properties: ["order_id": "o-9921", "total": 2598, "email": "ann@example.test"],
                deliveries: [
                    EventDelivery(
                        destination: "analytics", status: .sentWithChanges, sentName: "purchase_v2",
                        sentProperties: ["order_id": "o-9921", "total": 2598], droppedKeys: ["email"])
                ])
        ]
    }

    static func crashes() -> [CrashEntry] {
        [
            CrashEntry(
                kind: .uncaught, type: "NSInvalidArgumentException", message: "Cart was cleared while checking out",
                stackTrace: """
                    0   Shopfront   CartRepository.total() + 84
                    1   Shopfront   CheckoutViewModel.pay() + 57
                    2   Shopfront   CheckoutScreen.body.getter + 41
                    """,
                threadName: "main", timestamp: at(3_600)),
            CrashEntry(
                kind: .handledError, type: "URLError",
                message: "A server with the specified hostname could not be found.",
                stackTrace: nil, threadName: "com.apple.network", timestamp: at(1_800)),
            CrashEntry(
                kind: .breadcrumb, type: "navigation", message: "opened checkout", stackTrace: nil,
                threadName: nil, timestamp: at(1_790)),
            CrashEntry(
                kind: .abnormalExit, type: "Abnormal exit", message: "Ended in the foreground with no clean exit",
                stackTrace: nil, threadName: nil, timestamp: at(900))
        ]
    }

    /// Launch times for each metric, oldest first.
    static func launches(count: Int) -> [(LaunchMetric, Int)] {
        var samples: [(LaunchMetric, Int)] = []
        for i in 0..<count {
            samples.append((.coldStart, 820 + (i * 37) % 240))
            samples.append((.hotStart, 150 + (i * 11) % 60))
            samples.append((.fullyDrawn, 1_350 + (i * 53) % 400))
        }
        return samples
    }
}
