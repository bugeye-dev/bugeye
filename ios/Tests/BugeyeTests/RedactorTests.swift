import XCTest
@testable import Bugeye

final class RedactorTests: XCTestCase {
    private let mask = Redactor.mask

    func testMaskIsTheSharedBullets() {
        XCTAssertEqual(mask, "••••")
    }

    func testHeaderNamesUseTheSharedWordRule() {
        let headers = [
            "AUTHORIZATION": "Bearer abc", "Cookie": "a=b", "X-CSRF-Token": "c", "X-Amz-Security-Token": "s",
            "Api-Key": "k", "X-Session-Id": "i", "Accept": "json", "X-Authority": "keep"
        ]
        let masked = Redactor.maskHeaders(HeaderPair.pairs(from: headers))
        func value(_ name: String) -> String? { masked.firstValue(of: name) }
        for name in ["AUTHORIZATION", "Cookie", "X-CSRF-Token", "X-Amz-Security-Token", "Api-Key", "X-Session-Id"] {
            XCTAssertEqual(value(name), mask, name)
        }
        XCTAssertEqual(value("Accept"), "json")
        XCTAssertEqual(value("X-Authority"), "keep")
    }

    func testStandardChallengeHeadersStayReadable() {
        let headers = [
            "Access-Control-Allow-Credentials": "true", "WWW-Authenticate": "Bearer error=\"invalid_token\"",
            "proxy-authenticate": "Basic", "Authorization": "Bearer abc", "Proxy-Authorization": "Basic x",
            "Set-Cookie": "a=1"
        ]
        let masked = Redactor.maskHeaders(HeaderPair.pairs(from: headers))
        XCTAssertEqual(masked.firstValue(of: "Access-Control-Allow-Credentials"), "true")
        XCTAssertEqual(masked.firstValue(of: "WWW-Authenticate"), "Bearer error=\"invalid_token\"")
        XCTAssertEqual(masked.firstValue(of: "proxy-authenticate"), "Basic")
        for name in ["Authorization", "Proxy-Authorization", "Set-Cookie"] {
            XCTAssertEqual(masked.firstValue(of: name), mask, name)
        }
    }

    func testNameRule() {
        for name in [
            "token", "refresh_Token", "PASSWORD", "passwd", "client_secret", "otp", "apikey", "x_api_key",
            "oauth", "sessionId", "Cookie", "credentials", "PHPSESSID", "JSESSIONID", "cardPin", "X-Amz-Signature",
            "privateKey"
        ] {
            XCTAssertTrue(Redactor.isSensitiveName(name), name)
        }
        for name in ["name", "page", "id", "email", "footprint", "hotpath", "author", "authors", "authority", "sidebar"]
        {
            XCTAssertFalse(Redactor.isSensitiveName(name), name)
        }
    }

    func testWordsSplitOnPunctuationAndCamelCase() {
        XCTAssertEqual(Redactor.words(of: "X-CSRF-Token"), ["x", "csrf", "token"])
        XCTAssertEqual(Redactor.words(of: "cardPin"), ["card", "pin"])
        XCTAssertEqual(Redactor.words(of: "snake_case.name"), ["snake", "case", "name"])
    }

    func testQueryValuesAreMaskedAndTheRestOfTheURLIsUntouched() {
        let url = "https://a.test/p?page=2&access_token=abc%20def&q=a+b&flag&Session=1"
        XCTAssertEqual(Redactor.maskURL(url), "https://a.test/p?page=2&access_token=••••&q=a+b&flag&Session=••••")
        XCTAssertEqual(Redactor.maskURL("https://a.test/p"), "https://a.test/p")
        XCTAssertEqual(Redactor.maskURL("https://a.test/p?a=1"), "https://a.test/p?a=1")
    }

    func testFragmentPairsAreMaskedAndPlainFragmentsAreNot() {
        XCTAssertEqual(
            Redactor.maskURL("https://a.test/cb#access_token=eyJ&state=1&id_token=x"),
            "https://a.test/cb#access_token=••••&state=1&id_token=••••")
        XCTAssertEqual(Redactor.maskURL("https://a.test/p#section-2"), "https://a.test/p#section-2")
    }

    func testUserinfoPasswordIsMasked() {
        XCTAssertEqual(
            Redactor.maskURL("https://user:pass@host.test:8443/p?x=1"), "https://user:••••@host.test:8443/p?x=1")
        XCTAssertEqual(Redactor.maskURL("https://user@host.test/p"), "https://user@host.test/p")
        XCTAssertEqual(Redactor.maskURL("https://host.test/a@b:c"), "https://host.test/a@b:c")
    }

    func testJSONKeysAreMaskedAtAnyDepth() throws {
        let body =
            #"{"user":"ana","password":"hunter2","nested":{"refreshToken":"r","list":[{"otp":"123456","n":1}]},"ok":true}"#
        let masked = Redactor.maskBody(body, contentType: "application/json")
        XCTAssertEqual(
            masked,
            #"{"user":"ana","password":"••••","nested":{"refreshToken":"••••","list":[{"otp":"••••","n":1}]},"ok":true}"#
        )
        XCTAssertFalse(masked.contains("hunter2"))
    }

    func testNonSensitiveJSONComesBackByteIdentical() {
        let body = "{ \"z\" : 10.10,\n  \"a\" : 1.0, \"big\": 12345678901234567890123, \"slash\":\"a\\/b\" }"
        XCTAssertEqual(Redactor.maskBody(body), body)
    }

    func testMaskingKeepsTheRestOfTheJSONByteForByte() {
        let body = "{ \"z\" : 10.10, \"token\" :  {\"x\":[1,\"}\"]} , \"a\" : 1.0 }"
        XCTAssertEqual(Redactor.maskBody(body), "{ \"z\" : 10.10, \"token\" :  \"••••\" , \"a\" : 1.0 }")
    }

    func testTruncatedJSONIsMaskedBestEffort() {
        let cut = #"{"user":"bob","refresh_token":"abc","password":"unfinis"#
        XCTAssertEqual(Redactor.maskBody(cut), #"{"user":"bob","refresh_token":"••••","password":"••••"#)
        XCTAssertFalse(Redactor.maskBody(cut).contains("unfinis"))
    }

    func testFormBodiesAreMaskedPairByPair() {
        let form = "grant_type=password&username=u&password=p&refresh_token=r&sidebar=1"
        XCTAssertEqual(
            Redactor.maskBody(form, contentType: "Application/X-WWW-Form-Urlencoded; charset=utf-8"),
            "grant_type=password&username=u&password=••••&refresh_token=••••&sidebar=1")
        XCTAssertEqual(Redactor.maskBody(form), form, "without the content type it is plain text")
    }

    func testTooLargeBodiesSkipParsing() {
        let huge = "[" + String(repeating: "1,", count: NetworkCapture.bodyCap) + "1]"
        XCTAssertEqual(Redactor.maskBody(huge), huge)
    }

    func testStorageValuesMaskedWholeForSensitiveKeysAndInsideForJSON() {
        XCTAssertEqual(Redactor.maskStorageValue("abc", forKey: "authToken"), mask)
        XCTAssertEqual(Redactor.maskStorageValue("plain", forKey: "theme"), "plain")
        XCTAssertEqual(
            Redactor.maskStorageValue(#"{"id":7,"token":"t"}"#, forKey: "currentUser"),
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
        XCTAssertEqual(exchange.maskedURL, "https://a.test/login?api_key=••••&page=1")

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

    // ICU returned no matches for strings of 64 KiB or more, so everything came back unmasked.
    func testLongValueBeforeASensitiveKeyIsStillMasked() {
        let text = "{\"blob\":\"" + String(repeating: "a", count: 200_000) + "\",\"access_token\":\"zzz\","
        let out = Redactor.maskBody(text)
        XCTAssertFalse(out.contains("zzz"))
        XCTAssertTrue(out.contains("\"access_token\":\"\(Redactor.mask)\""))
    }

    func testLongUnterminatedSensitiveValueIsMaskedToTheEnd() {
        let out = Redactor.maskBody("{\"access_token\":\"" + String(repeating: "z", count: 700_000))
        XCTAssertEqual(out, "{\"access_token\":\"\(Redactor.mask)")
    }

    func testDeeplyNestedAndEscapeHeavyTextStaysLinear() {
        let nested = String(repeating: "[", count: 200_000) + "{\"password\":\"p\"}"
        XCTAssertFalse(Redactor.maskBody(nested).contains("\"p\""))
        _ = Redactor.maskBody("\"" + String(repeating: "\\\"", count: 300_000))
    }

    func testCurlMasksFormBodies() {
        var request = URLRequest(url: URL(string: "https://a.test/oauth/token")!)
        request.httpMethod = "POST"
        request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "content-type")
        let body = "grant_type=password&username=u&password=p"
        let exchange = HttpExchange(request: request, requestBody: .captured(text: body, bytes: body.utf8.count))
        XCTAssertTrue(exchange.curlCommand.contains("--data 'grant_type=password&username=u&password=••••'"))
        XCTAssertTrue(exchange.unmaskedCurlCommand.contains("password=p"))
    }

    func testPersistedWebVisitHasMaskedURLs() {
        var visit = WebVisit(startedAt: Date(), requestedURL: "https://a.test/?token=t1&x=1")
        visit.navigations = [.init(url: "https://a.test/cb#access_token=t2", phase: .finished, timestamp: Date())]
        let saved = visit.persistable
        XCTAssertEqual(saved.requestedURL, "https://a.test/?token=••••&x=1")
        XCTAssertEqual(saved.navigations.first?.url, "https://a.test/cb#access_token=••••")
        XCTAssertEqual(visit.requestedURL, "https://a.test/?token=t1&x=1", "memory keeps the real URL")
    }

    func testWebTrailJSONMasksURLsByDefault() {
        var visit = WebVisit(startedAt: Date(), requestedURL: "https://a.test/?token=t1")
        visit.navigations = [
            .init(url: "https://u:pw@a.test/cb#code=c1&id_token=t2", phase: .finished, timestamp: Date())
        ]
        let masked = WebVisitDetailView.json(visit)
        for secret in ["t1", "t2", "pw"] { XCTAssertFalse(masked.contains(secret), secret) }
        XCTAssertTrue(WebVisitDetailView.json(visit, masked: false).contains("t1"))
    }

    func testOnlyStrictJSONContainersAreRecognised() {
        let valid = [
            #"{"a":1}"#, "[]", "{}", #" {"a" : [1, -2.5e+3, true, false, null, "x\u00e9\n"] } "#, #"[{"a":{}}]"#,
            #"{"a":1,"a":2}"#, "[0]", "[-0.5]"
        ]
        for text in valid { XCTAssertTrue(StrictJSON.isContainer(Array(text.utf8)), text) }
        let invalid = [
            "{'a':1}", #"{"a":'x'}"#, #"{"a":1,}"#, "[1,2,]", "{a:1}", #"{/*c*/"a":1}"#, #"{"a":1}//c"#, #"{"a":NaN}"#,
            "{\"a\":\"line\nbreak\"}", #"{"a":01}"#, #"{"a":+1}"#, #"{"a":.5}"#, #"{"a":1.}"#, #"{"a":0x10}"#,
            #"{"a":"\x41"}"#, #"{"a":1} {"b":2}"#, #"{"a":1}x"#, "\u{FEFF}{\"a\":1}", #"["a" "b"]"#, #"{"a" 1}"#,
            #"{,"a":1}"#, #"[,1]"#, "[", #"{"a":"#, "1", #""x""#, "", "null", #"{"a":"\u12G4"}"#, #"{"a":tru}"#
        ]
        for text in invalid { XCTAssertFalse(StrictJSON.isContainer(Array(text.utf8)), text.debugDescription) }
    }

    func testLenientJSONFallsBackToTheTextScannerAndIsStillMasked() {
        let cases: [(input: String, expected: String)] = [
            (#"{'user':'ann',"password":"hunter2"}"#, #"{'user':'ann',"password":"••••"}"#),
            (#"{"user":"ann","password":"hunter2",}"#, #"{"user":"ann","password":"••••",}"#),
            (#"[{"token":"abc"},]"#, #"[{"token":"••••"},]"#),
            (#"{user:"ann","apiKey":"k1"}"#, #"{user:"ann","apiKey":"••••"}"#),
            (#"{/* note */"secret":"s","n":1}"#, #"{/* note */"secret":"••••","n":1}"#),
            (#"{"a":1} // trailing"# + "\n" + #"{"token":"t"}"#, #"{"a":1} // trailing"# + "\n" + #"{"token":"••••"}"#)
        ]
        for (input, expected) in cases {
            XCTAssertEqual(Redactor.maskBody(input, contentType: "application/json"), expected, input)
        }
    }

    func testLenientJSONIsNotParsedSoNestedStringifiedJSONIsLeftToTheLinearScan() {
        let strict = #"{"data":"{\"token\":\"x\"}"}"#
        XCTAssertFalse(Redactor.maskBody(strict, contentType: "application/json").contains("\\\"x\\\""))
        let lenient = #"{"data":"{\"token\":\"x\"}",}"#
        XCTAssertEqual(Redactor.maskBody(lenient, contentType: "application/json"), lenient)
    }

    func testAByteOrderMarkIsNotStrictJSONAndTheTextComesBackUnchanged() {
        let withBOM = "\u{FEFF}" + #"{"a":1}"#
        XCTAssertEqual(Redactor.maskBody(withBOM, contentType: "application/json"), withBOM)
    }
}
