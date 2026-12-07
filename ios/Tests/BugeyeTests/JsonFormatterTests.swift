import SwiftUI
import UIKit
import XCTest

@testable import Bugeye

final class JsonFormatterTests: XCTestCase {
    private func formatted(_ text: String) -> String? { JsonFormatter.formattedText(text) }

    func testKeysKeepTheirOrder() {
        XCTAssertEqual(
            formatted(#"{"z":1,"a":{"y":true,"b":null},"m":[]}"#),
            """
            {
              "z": 1,
              "a": {
                "y": true,
                "b": null
              },
              "m": []
            }
            """)
    }

    func testNumbersKeepTheirTokens() {
        XCTAssertEqual(
            formatted("[1.0, 1e3, -0, 12345678901234567890, 0.1, 2E-7, 1.50]"),
            "[\n  1.0,\n  1e3,\n  -0,\n  12345678901234567890,\n  0.1,\n  2E-7,\n  1.50\n]")
    }

    func testStringsKeepUnicodeAndEscapes() {
        let text = #"{"café":"☕️ \"q\" \\ \n \/ 😀","ünï":"日本"}"#
        XCTAssertEqual(
            formatted(text),
            #"""
            {
              "café": "☕️ \"q\" \\ \n \/ 😀",
              "ünï": "日本"
            }
            """#)
        XCTAssertEqual(formatted(#"{"u":"https://a.test/x"}"#), "{\n  \"u\": \"https://a.test/x\"\n}")
    }

    func testEmptyContainersStayOnOneLine() {
        XCTAssertEqual(formatted(#"{"a":{},"b":[ ]}"#), "{\n  \"a\": {},\n  \"b\": []\n}")
        XCTAssertEqual(formatted(" { } "), "{}")
        XCTAssertEqual(formatted("[]"), "[]")
    }

    func testDeepNestingFormatsWithoutRecursion() throws {
        let depth = 500
        let deep = String(repeating: "[", count: depth) + String(repeating: "]", count: depth)
        guard case .formatted(let lines) = JsonFormatter.format(deep) else { return XCTFail("deep but valid") }
        XCTAssertEqual(lines.lineCount, depth * 2 - 1)
        XCTAssertEqual(lines.depths.max(), UInt16(depth - 1))

        let tooDeep = String(repeating: "[", count: 600) + String(repeating: "]", count: 600)
        guard case .tooDeep = JsonFormatter.format(tooDeep) else { return XCTFail("past the limit") }
        let document = JsonDocument.make(tooDeep)
        XCTAssertEqual(document.note, JsonDocument.tooDeepNote)
        XCTAssertEqual(document.copyText, tooDeep)
    }

    func testInvalidJSONSaysWhereAndWhy() {
        func error(_ text: String) -> String? { JsonFormatter.validate(text)?.description }
        XCTAssertEqual(error("{\n  \"a\": 1\n  \"b\": 2\n}"), "Error at line 3, column 3: expected ','")
        XCTAssertEqual(error(#"{"a":1,}"#), "Error at line 1, column 8: expected a key")
        XCTAssertEqual(error("[1,]"), "Error at line 1, column 4: expected a value")
        XCTAssertEqual(error(#"{"a" 1}"#), "Error at line 1, column 6: expected ':'")
        XCTAssertEqual(error(#"{"a":tru}"#), "Error at line 1, column 6: expected a value")
        XCTAssertEqual(error(#"["a\q"]"#), "Error at line 1, column 4: invalid escape")
        XCTAssertEqual(error("[\"abc\n\"]"), "Error at line 1, column 2: unterminated string")
        XCTAssertEqual(error("[\"a\tb\"]"), "Error at line 1, column 4: control character in string")
        XCTAssertEqual(error("[1.]"), "Error at line 1, column 2: invalid number")
        XCTAssertEqual(error("[01]"), "Error at line 1, column 3: expected ','")
        XCTAssertEqual(error("{} x"), "Error at line 1, column 4: unexpected text after the JSON")
        XCTAssertEqual(error("{\"a\": [1, 2"), "Error at line 1, column 12: unexpected end")
        XCTAssertEqual(error("[\"日本\" 1]"), "Error at line 1, column 7: expected ','", "columns count code points")
        XCTAssertNil(error("<html>"), "text that is not JSON is not checked")
        XCTAssertNil(error(#"{"ok": [true, false, null, -1.5e+3]}"#))
    }

    func testInvalidAndTruncatedTextIsShownAsReceived() {
        let truncated = #"{"items":[{"id":1},{"id":2"#
        let document = JsonDocument.make(truncated)
        XCTAssertFalse(document.isJSON)
        XCTAssertEqual(document.note, JsonDocument.notValidNote)
        XCTAssertEqual(document.copyText, truncated)
        XCTAssertNil(JsonDocument.make(#"{"token":"abc"# + FieldCap.marker).note, "the marker is the note")
    }

    func testTextThatIsNotJSONHasNoNote() {
        let html = "<html>\r\n<body>hi</body>\r\n</html>"
        let page = JsonDocument.make(html)
        XCTAssertNil(page.note)
        XCTAssertEqual(page.rowCount, 3)
        XCTAssertEqual(page.rowText(0), "<html>")
        XCTAssertEqual(page.copyText, html, "copied as received")
        XCTAssertNil(JsonDocument.make("\"ok\"").note)
        XCTAssertNil(JsonDocument.make("42").note)
    }

    func testCopyIsTheFormattedText() {
        let document = JsonDocument.make(#"{"a":[1,{"b":2}]}"#)
        XCTAssertEqual(document.copyText, "{\n  \"a\": [\n    1,\n    {\n      \"b\": 2\n    }\n  ]\n}")
        XCTAssertEqual(document.rowDepths, [0, 1, 2, 2, 3, 2, 1, 0])
        XCTAssertEqual(document.rowText(4), #""b": 2"#, "rows leave the indent to the view")
    }

    func testLongLinesBecomeRowsThatCopyAsOneLine() {
        let long = String(repeating: "x", count: 3_000)
        let document = JsonDocument.make(#"{"k":""# + long + #""}"#)
        XCTAssertEqual(document.rowContinues, [false, false, true, true, false])
        for row in 0..<document.rowCount {
            XCTAssertLessThanOrEqual(document.rowEnds[row] - document.rowStarts[row], Int32(JsonDocument.maxRowBytes))
        }
        XCTAssertEqual(document.runs(row: 2).map(\.token), [.string], "a continued row keeps the string colour")
        XCTAssertEqual(document.copyText, "{\n  \"k\": \"\(long)\"\n}")
    }

    func testTokensGetTheirColours() {
        let document = JsonDocument.make(#"{"name":"Ann","age":-30.5,"ok":true,"none":null,"tags":["a"]}"#)
        func runs(_ row: Int) -> [String] {
            document.runs(row: row).map { run in
                let text = String(decoding: document.bytes[run.range], as: UTF8.self)
                return "\(run.token.map { "\($0)" } ?? "punctuation"):\(text)"
            }
        }
        XCTAssertEqual(runs(0), ["punctuation:{"])
        XCTAssertEqual(runs(1), [#"key:"name""#, "punctuation:: ", #"string:"Ann""#, "punctuation:,"])
        XCTAssertEqual(runs(2), [#"key:"age""#, "punctuation:: ", "number:-30.5", "punctuation:,"])
        XCTAssertEqual(runs(3), [#"key:"ok""#, "punctuation:: ", "literal:true", "punctuation:,"])
        XCTAssertEqual(runs(4), [#"key:"none""#, "punctuation:: ", "literal:null", "punctuation:,"])
        XCTAssertEqual(runs(6), [#"string:"a""#])
    }

    func testSyntaxColoursAreTheSpecHexes() {
        let cases: [(Color, UInt32, UInt32)] = [
            (BugeyeTheme.codeKey, 0x5B21B6, 0xC4B5FD),
            (BugeyeTheme.codeString, 0x9A3412, 0xFDBA74),
            (BugeyeTheme.codeNumber, 0x047857, 0x6EE7B7),
            (BugeyeTheme.codeLiteral, 0x1D4ED8, 0x93C5FD),
            (BugeyeTheme.codePunctuation, 0x676480, 0xA8A4BC)
        ]
        func hex(_ color: Color, _ style: UIUserInterfaceStyle) -> UInt32 {
            let resolved = UIColor(color).resolvedColor(with: UITraitCollection(userInterfaceStyle: style))
            var red: CGFloat = 0
            var green: CGFloat = 0
            var blue: CGFloat = 0
            resolved.getRed(&red, green: &green, blue: &blue, alpha: nil)
            return UInt32((red * 255).rounded()) << 16 | UInt32((green * 255).rounded()) << 8
                | UInt32((blue * 255).rounded())
        }
        for (color, light, dark) in cases {
            XCTAssertEqual(hex(color, .light), light)
            XCTAssertEqual(hex(color, .dark), dark)
        }
    }

    func testIndentedTextIsColouredLineByLine() {
        let text = "{\n  \"when\": 2026-12-07T09:40:48Z,\n  \"n\": 3,\n  \"list\": [\n    true\n  ]\n}"
        let document = JsonDocument.make(text, source: .indented)
        XCTAssertTrue(document.isJSON)
        XCTAssertEqual(document.rowDepths, [0, 1, 1, 1, 2, 1, 0])
        XCTAssertEqual(document.runs(row: 1).map(\.token), [.key, nil], "a date is not a number")
        XCTAssertEqual(document.runs(row: 2).map(\.token), [.key, nil, .number, nil])
        XCTAssertEqual(document.runs(row: 4).map(\.token), [.literal])
        XCTAssertEqual(document.copyText, text)
        XCTAssertFalse(JsonDocument.make("00 1f a2", source: .indented).isJSON, "hex bytes stay plain")
    }

    func testFormatAndTokenizeAMegabyte() {
        let text = Self.megabyte
        XCTAssertGreaterThanOrEqual(text.utf8.count, 1_000_000)
        var document: JsonDocument?
        measure { document = JsonDocument.make(text) }
        XCTAssertTrue(document?.isJSON == true)
    }

    /// About 1 MB of varied JSON.
    static let megabyte: String = {
        var items: [String] = []
        var size = 0
        var index = 0
        while size < 1_048_576 {
            let item =
                #"{"id":\#(index),"name":"Item \#(index)","price":\#(index % 97).5,"tags":["sale","new","\#(index % 7)"],"#
                + #""active":\#(index % 2 == 0),"meta":{"created":"2026-12-07T09:40:48Z","score":-0.25,"#
                + #""note":null,"text":"Café ☕️ \"quoted\" line\nbreak"}}"#
            items.append(item)
            size += item.utf8.count + 1
            index += 1
        }
        return "{\"items\":[" + items.joined(separator: ",") + "],\"count\":\(index)}"
    }()
}
