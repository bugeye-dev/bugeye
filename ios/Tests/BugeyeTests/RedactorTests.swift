import XCTest
@testable import Bugeye

final class RedactorTests: XCTestCase {
    private let mask = Redactor.mask

    func testMaskIsTheSharedBullets() {
        XCTAssertEqual(mask, "••••")
    }

    func testHeadersAreMatchedByExactNameIgnoringCase() {
        let headers = ["AUTHORIZATION": "Bearer abc", "Cookie": "a=b", "x-api-key": "k", "X-Auth-Token": "t",
                       "Proxy-Authorization": "p", "Set-Cookie": "s=1", "Accept": "json", "X-Authority": "keep"]
        let masked = Redactor.maskHeaders(headers)
        for name in ["AUTHORIZATION", "Cookie", "x-api-key", "X-Auth-Token", "Proxy-Authorization", "Set-Cookie"] {
            XCTAssertEqual(masked[name], mask, name)
        }
        XCTAssertEqual(masked["Accept"], "json")
        XCTAssertEqual(masked["X-Authority"], "keep", "headers are exact matches, not substrings")
    }

    func testKeysAreMatchedBySubstringIgnoringCase() {
        for key in ["token", "refresh_Token", "PASSWORD", "passwd", "client_secret", "otp", "apikey", "x_api_key",
                    "oauth", "sessionId", "Cookie", "credentials"] {
            XCTAssertTrue(Redactor.isSensitiveKey(key), key)
        }
        for key in ["name", "page", "id", "email"] {
            XCTAssertFalse(Redactor.isSensitiveKey(key), key)
        }
    }

    func testQueryValuesAreMaskedAndTheRestOfTheURLIsUntouched() {
        let url = "https://a.test/p?page=2&access_token=abc%20def&q=a+b&flag&Session=1#frag?token=x"
        XCTAssertEqual(Redactor.maskQuery(inURL: url),
                       "https://a.test/p?page=2&access_token=••••&q=a+b&flag&Session=••••#frag?token=x")
        XCTAssertEqual(Redactor.maskQuery(inURL: "https://a.test/p"), "https://a.test/p")
        XCTAssertEqual(Redactor.maskQuery(inURL: "https://a.test/p?a=1"), "https://a.test/p?a=1")
    }

    func testJSONKeysAreMaskedAtAnyDepth() throws {
        let body = #"{"user":"ana","password":"hunter2","nested":{"refreshToken":"r","list":[{"otp":"123456","n":1}]},"ok":true}"#
        let masked = Redactor.maskJSON(body)
        let object = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(masked.utf8)) as? [String: Any])
        XCTAssertEqual(object["password"] as? String, mask)
        XCTAssertEqual(object["user"] as? String, "ana")
        XCTAssertEqual(object["ok"] as? Bool, true)
        let nested = try XCTUnwrap(object["nested"] as? [String: Any])
        XCTAssertEqual(nested["refreshToken"] as? String, mask)
        let item = try XCTUnwrap((nested["list"] as? [[String: Any]])?.first)
        XCTAssertEqual(item["otp"] as? String, mask)
        XCTAssertEqual(item["n"] as? Int, 1)
        XCTAssertFalse(masked.contains("hunter2"))
    }

    func testNonJSONAndTooLargeBodiesAreReturnedUnchanged() {
        XCTAssertEqual(Redactor.maskJSON("password=hunter2"), "password=hunter2")
        XCTAssertEqual(Redactor.maskJSON("\"just a string\""), "\"just a string\"")
        let huge = "[" + String(repeating: "1,", count: NetworkCapture.bodyCap) + "1]"
        XCTAssertEqual(Redactor.maskJSON(huge), huge)
    }

    func testStorageValuesMaskedWholeForSensitiveKeysAndInsideForJSON() {
        XCTAssertEqual(Redactor.maskStorageValue("abc", forKey: "authToken"), mask)
        XCTAssertEqual(Redactor.maskStorageValue("plain", forKey: "theme"), "plain")
        XCTAssertEqual(Redactor.maskStorageValue(#"{"id":7,"token":"t"}"#, forKey: "currentUser"),
                       #"{"id":7,"token":"••••"}"#)
        XCTAssertNil(Redactor.maskStorageValue(nil, forKey: "authToken"))
    }

    func testCurlIsMaskedByDefaultAndVerbatimOnRequest() {
        var request = URLRequest(url: URL(string: "https://a.test/login?api_key=K1&page=1")!)
        request.httpMethod = "POST"
        request.setValue("Bearer live", forHTTPHeaderField: "Authorization")
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        let body = #"{"password":"hunter2","name":"ana"}"#
        let exchange = HttpExchange(request: request, requestBody: .captured(text: body, bytes: body.utf8.count))

        let masked = exchange.curlCommand
        XCTAssertFalse(masked.contains("Bearer live"))
        XCTAssertFalse(masked.contains("K1"))
        XCTAssertFalse(masked.contains("hunter2"))
        XCTAssertTrue(masked.contains("Authorization: ••••"))
        XCTAssertTrue(masked.contains("page=1"))
        XCTAssertTrue(masked.contains("Content-Type: application/json"))

        let raw = exchange.unmaskedCurlCommand
        XCTAssertTrue(raw.contains("Bearer live"))
        XCTAssertTrue(raw.contains("api_key=K1"))
        XCTAssertTrue(raw.contains("hunter2"))
    }
}
