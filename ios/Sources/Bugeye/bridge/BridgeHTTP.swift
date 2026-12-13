import Foundation

enum BridgeLimits {
    static let headerBytes = 16 * 1024
    static let headerCount = 64
    static let bodyBytes = 64 * 1024
    /// The whole request must arrive within this, so a stalled client frees its slot.
    static var requestSeconds: TimeInterval = 10
    static let maxClients = 5
    /// A backstop on open sockets, apart from the five named clients.
    static let maxConnections = 32
    static let clientNameLength = 40
}

struct BridgeRequest {
    var method: String
    var path: String
    var query: [String: String] = [:]
    /// Names are lowercased.
    var headers: [String: String] = [:]
    var body = Data()

    func header(_ name: String) -> String? { headers[name.lowercased()] }
}

struct BridgeResponse {
    var status: Int
    var contentType = "application/json; charset=utf-8"
    var headers: [String: String] = [:]
    var body: Data

    static func json(_ object: Any, status: Int = 200) -> BridgeResponse {
        let data =
            (try? JSONSerialization.data(
                withJSONObject: object, options: [.sortedKeys, .withoutEscapingSlashes])) ?? Data("{}".utf8)
        return BridgeResponse(status: status, body: data)
    }

    static func error(_ status: Int, _ code: String, _ message: String) -> BridgeResponse {
        json(["error": ["code": code, "message": message]], status: status)
    }

    static let notFound = error(404, "not_found", "No such endpoint.")

    func serialized() -> Data {
        var head = "HTTP/1.1 \(status) \(ReasonPhrase.of(status))\r\n"
        head += "Content-Type: \(contentType)\r\nContent-Length: \(body.count)\r\n"
        head += "Cache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\n"
        for (name, value) in headers.sorted(by: { $0.key < $1.key }) { head += "\(name): \(value)\r\n" }
        head += "\r\n"
        return Data(head.utf8) + body
    }
}

/// Reads one HTTP/1.1 request, with hard limits on the head and the body. No chunked bodies, no pipelining.
struct BridgeRequestParser {
    enum Failure: Error, Equatable {
        case malformed(String)
        case headerTooLarge
        case bodyTooLarge
        case unsupported

        var response: BridgeResponse {
            switch self {
            case .malformed(let why): return .error(400, "bad_request", why)
            case .headerTooLarge: return .error(431, "bad_request", "Request headers are too large.")
            case .bodyTooLarge: return .error(413, "bad_request", "Request body is too large.")
            case .unsupported: return .error(501, "bad_request", "Chunked bodies are not supported.")
            }
        }
    }

    enum Step {
        case needMore
        /// The client sent `Expect: 100-continue`; answer it, then keep reading.
        case sendContinue
        case done(BridgeRequest)
    }

    private var buffer = Data()
    private var head: BridgeRequest?
    private var bodyLength = 0
    private var bodyStart = 0
    private var askedToContinue = false

    mutating func feed(_ data: Data) throws -> Step {
        buffer.append(data)
        if head == nil {
            let marker = Data("\r\n\r\n".utf8)
            guard let end = buffer.range(of: marker) else {
                if buffer.count > BridgeLimits.headerBytes { throw Failure.headerTooLarge }
                return .needMore
            }
            if end.upperBound > BridgeLimits.headerBytes { throw Failure.headerTooLarge }
            head = try Self.parseHead(buffer[..<end.lowerBound])
            bodyStart = end.upperBound
            bodyLength = try Self.contentLength(of: head!)
        }
        guard var request = head else { return .needMore }
        if buffer.count - bodyStart < bodyLength {
            if !askedToContinue, request.header("expect")?.lowercased() == "100-continue" {
                askedToContinue = true
                return .sendContinue
            }
            return .needMore
        }
        request.body = Data(buffer[bodyStart..<(bodyStart + bodyLength)])
        return .done(request)
    }

    private static func contentLength(of request: BridgeRequest) throws -> Int {
        if request.header("transfer-encoding") != nil { throw Failure.unsupported }
        guard let raw = request.header("content-length") else { return 0 }
        guard !raw.isEmpty, raw.utf8.allSatisfy({ $0 >= 0x30 && $0 <= 0x39 }), raw.count <= 10, let length = Int(raw)
        else { throw Failure.malformed("Bad Content-Length.") }
        if length > BridgeLimits.bodyBytes { throw Failure.bodyTooLarge }
        return length
    }

    private static func parseHead(_ bytes: Data) throws -> BridgeRequest {
        guard let text = String(data: bytes, encoding: .utf8) else { throw Failure.malformed("Headers are not UTF-8.") }
        var lines = text.components(separatedBy: "\r\n")
        let requestLine = lines.removeFirst().split(separator: " ", omittingEmptySubsequences: false)
        guard requestLine.count == 3, requestLine[2] == "HTTP/1.1" || requestLine[2] == "HTTP/1.0" else {
            throw Failure.malformed("Bad request line.")
        }
        let method = String(requestLine[0])
        guard !method.isEmpty, method.count <= 10, method.allSatisfy({ ("A"..."Z").contains($0) }) else {
            throw Failure.malformed("Bad method.")
        }
        let target = String(requestLine[1])
        guard target.hasPrefix("/"), !target.contains("\0") else { throw Failure.malformed("Bad target.") }
        var request = BridgeRequest(method: method, path: "")
        let parts = target.split(separator: "?", maxSplits: 1, omittingEmptySubsequences: false)
        guard let path = String(parts[0]).removingPercentEncoding, !path.contains("\0") else {
            throw Failure.malformed("Bad path encoding.")
        }
        request.path = path
        if parts.count == 2 { request.query = query(from: parts[1]) }

        guard lines.count <= BridgeLimits.headerCount else { throw Failure.headerTooLarge }
        for line in lines {
            guard let colon = line.firstIndex(of: ":"), colon != line.startIndex else {
                throw Failure.malformed("Bad header line.")
            }
            let name = String(line[..<colon])
            guard name.utf8.allSatisfy({ isTokenByte($0) }) else { throw Failure.malformed("Bad header name.") }
            let value = line[line.index(after: colon)...].trimmingCharacters(in: .whitespaces)
            let key = name.lowercased()
            if let seen = request.headers[key] {
                // Two different lengths is request smuggling; any other repeat joins like HTTP says.
                if key == "content-length", seen != value { throw Failure.malformed("Conflicting Content-Length.") }
                request.headers[key] = key == "content-length" ? value : seen + ", " + value
            } else {
                request.headers[key] = value
            }
        }
        return request
    }

    private static func isTokenByte(_ byte: UInt8) -> Bool {
        switch byte {
        case 0x30...0x39, 0x41...0x5A, 0x61...0x7A: return true
        default: return "!#$%&'*+-.^_`|~".utf8.contains(byte)
        }
    }

    static func query(from raw: Substring) -> [String: String] {
        var result: [String: String] = [:]
        for pair in raw.split(separator: "&") {
            let kv = pair.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)
            func decode(_ part: Substring) -> String {
                let plain = part.replacingOccurrences(of: "+", with: " ")
                return plain.removingPercentEncoding ?? plain
            }
            let name = decode(kv[0])
            if !name.isEmpty, result[name] == nil { result[name] = kv.count == 2 ? decode(kv[1]) : "" }
        }
        return result
    }
}
