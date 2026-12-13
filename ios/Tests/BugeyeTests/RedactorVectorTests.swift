import XCTest
@testable import Bugeye

final class RedactorVectorTests: XCTestCase {
    private struct NameCase: Decodable { let name: String; let sensitive: Bool }
    private struct HeaderCase: Decodable { let name: String; let value: String; let expected: String }
    private struct TextCase: Decodable { let input: String; let contentType: String?; let expected: String }

    private static let root = URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent().deletingLastPathComponent()
        .deletingLastPathComponent().deletingLastPathComponent()

    private func load<T: Decodable>(_ file: String, as type: [T].Type) throws -> [T] {
        let url = Self.root.appendingPathComponent("spec/fixtures/redaction/\(file)")
        guard FileManager.default.fileExists(atPath: url.path) else {
            throw XCTSkip("spec/fixtures/redaction/\(file) does not exist yet")
        }
        return try JSONDecoder().decode(type, from: Data(contentsOf: url))
    }

    private static func parsed(_ text: String) -> Any? {
        try? JSONSerialization.jsonObject(with: Data(text.utf8))
    }

    private struct FreeTextCase: Decodable { let input: String; let expected: String }

    func testFreeTextVectors() throws {
        let cases = try load("free-text.json", as: [FreeTextCase].self)
        XCTAssertFalse(cases.isEmpty)
        for item in cases {
            XCTAssertEqual(BridgeFreeText.mask(item.input), item.expected, item.input)
        }
    }

    func testNameVectors() throws {
        let cases = try load("names.json", as: [NameCase].self)
        XCTAssertFalse(cases.isEmpty)
        for item in cases {
            XCTAssertEqual(Redactor.isSensitiveName(item.name), item.sensitive, item.name)
        }
    }

    func testURLVectors() throws {
        let cases = try load("urls.json", as: [TextCase].self)
        XCTAssertFalse(cases.isEmpty)
        for item in cases {
            XCTAssertEqual(Redactor.maskURL(item.input), item.expected, item.input)
        }
    }

    func testBodyVectors() throws {
        let cases = try load("bodies.json", as: [TextCase].self)
        XCTAssertFalse(cases.isEmpty)
        for item in cases {
            let actual = Redactor.maskBody(item.input, contentType: item.contentType)
            // Key order and whitespace of masked JSON are unspecified, so compare parsed values.
            if let a = Self.parsed(actual), let e = Self.parsed(item.expected) {
                XCTAssertTrue((a as AnyObject).isEqual(e), "\(item.input) -> \(actual)")
            } else {
                XCTAssertEqual(actual, item.expected, item.input)
            }
        }
    }

    func testHeaderVectors() throws {
        let cases = try load("headers.json", as: [HeaderCase].self)
        XCTAssertFalse(cases.isEmpty)
        for item in cases {
            XCTAssertEqual(Redactor.maskHeaderValue(name: item.name, value: item.value), item.expected, item.name)
            let masked = Redactor.maskHeaders([HeaderPair(name: item.name, value: item.value)])
            XCTAssertEqual(masked.first?.value, item.expected, item.name)
        }
    }
}
