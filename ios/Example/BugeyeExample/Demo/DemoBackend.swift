import Foundation

/// A fake shop API for the `-demo` tour, so it runs offline and shows the same data every time.
final class DemoBackend: URLProtocol {
    static let host = "api.fernway.example"

    struct Reply {
        var status: Int
        var latency: TimeInterval
        var body: String
    }

    override class func canInit(with request: URLRequest) -> Bool { request.url?.host == host }

    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        let reply = Self.reply(for: request)
        DispatchQueue.global().asyncAfter(deadline: .now() + reply.latency) { [weak self] in
            guard let self, let url = self.request.url else { return }
            let headers = [
                "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store",
                "X-Request-Id": "req_\(abs(url.path.hashValue) % 90_000 + 10_000)"
            ]
            let response = HTTPURLResponse(
                url: url, statusCode: reply.status, httpVersion: "HTTP/1.1", headerFields: headers)!
            self.client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            self.client?.urlProtocol(self, didLoad: Data(reply.body.utf8))
            self.client?.urlProtocolDidFinishLoading(self)
        }
    }

    override func stopLoading() {}

    static func reply(for request: URLRequest) -> Reply {
        switch (request.httpMethod ?? "GET", request.url?.path ?? "") {
        case ("GET", "/v1/session"):
            return Reply(status: 200, latency: 0.12, body: #"{"userId":"u-2048","tier":"member","region":"eu-west"}"#)
        case ("GET", "/v1/products"):
            return Reply(status: 200, latency: 0.14, body: products)
        case ("GET", "/v1/cart"):
            return Reply(status: 200, latency: 0.09, body: cart)
        case ("GET", "/v1/promos/winter"):
            return Reply(status: 404, latency: 0.08, body: #"{"error":"promo_not_found","promo":"winter"}"#)
        case ("POST", "/v1/events"):
            return Reply(status: 202, latency: 0.06, body: #"{"accepted":3}"#)
        case ("GET", "/v1/stores/nearby"):
            return Reply(status: 200, latency: 0.21, body: #"{"stores":[{"id":"s-14","city":"Lisbon","open":true}]}"#)
        case ("GET", "/v1/recommendations"):
            return Reply(status: 200, latency: 6.5, body: #"{"items":["p-412","p-518"],"reason":"recently_viewed"}"#)
        case ("GET", "/v1/inventory"):
            return Reply(status: 200, latency: 0.11, body: #"{"p-101":24,"p-204":3,"p-412":11,"p-518":0}"#)
        case ("POST", "/v1/wishlist"):
            return Reply(status: 201, latency: 0.09, body: #"{"saved":true,"count":4}"#)
        case ("GET", "/v1/reviews"):
            return Reply(status: 200, latency: 0.16, body: #"{"average":4.7,"count":212}"#)
        case ("POST", "/v1/checkout"):
            return Reply(status: 200, latency: 0.42, body: checkout)
        default:
            return Reply(status: 404, latency: 0.05, body: #"{"error":"not_found"}"#)
        }
    }

    private static let products = """
        {"page":1,"total":4,"items":[\
        {"id":"p-101","name":"Canvas tote","price":48.0,"currency":"USD","colour":"sand","inStock":true},\
        {"id":"p-204","name":"Rain jacket","price":129.0,"currency":"USD","colour":"slate","inStock":true},\
        {"id":"p-412","name":"Camp stove","price":64.0,"currency":"USD","colour":"ember","inStock":true},\
        {"id":"p-518","name":"Trail pack","price":89.0,"currency":"USD","colour":"moss","inStock":false}]}
        """

    private static let cart = """
        {"cartId":"c-3317","items":[{"id":"p-101","qty":1},{"id":"p-204","qty":1}],\
        "subtotal":177.0,"currency":"USD"}
        """

    private static let checkout = """
        {"orderId":"o-9921","status":"confirmed","total":177.0,"currency":"USD","eta":"2026-12-11"}
        """
}

enum DemoSessions {
    /// Bugeye forwards each captured call through a session of its own, made from the default
    /// configuration, so the fake backend has to sit in that configuration too.
    static func routeThroughBackend() {
        let type: AnyClass = URLSessionConfiguration.self
        guard let original = class_getClassMethod(type, NSSelectorFromString("defaultSessionConfiguration")),
            let replacement = class_getClassMethod(type, #selector(URLSessionConfiguration.demoDefault))
        else { return }
        method_exchangeImplementations(original, replacement)
    }
}

extension URLSessionConfiguration {
    // After the exchange this name runs the original.
    @objc class func demoDefault() -> URLSessionConfiguration {
        let configuration = demoDefault()
        configuration.protocolClasses = [DemoBackend.self] + (configuration.protocolClasses ?? [])
        return configuration
    }
}
