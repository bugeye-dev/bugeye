import XCTest
@testable import Bugeye

/// Every fixture in `spec/fixtures` that belongs to a persisted type goes through the iOS reader
/// and writer. Valid files must survive decode and re-encode; invalid ones must be rejected whole
/// or have their bad record skipped.
final class SpecConformanceTests: XCTestCase {

    private let specDirectory = URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
        .appendingPathComponent("spec")

    private func fixtures(_ folder: String, prefix: String) throws -> [URL] {
        let directory = specDirectory.appendingPathComponent("fixtures").appendingPathComponent(folder)
        let found = try FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)
            .filter { $0.lastPathComponent.hasPrefix(prefix) }
            .sorted { $0.lastPathComponent < $1.lastPathComponent }
        XCTAssertFalse(found.isEmpty, "no \(folder) fixtures with prefix \(prefix): is the spec path right?")
        return found
    }

    /// A private copy, because a reader renames files it cannot parse.
    private func copy(_ fixture: URL, into directory: URL) throws -> URL {
        let target = directory.appendingPathComponent(fixture.lastPathComponent)
        try FileManager.default.copyItem(at: fixture, to: target)
        return target
    }

    // MARK: - Normalising for semantic comparison

    private static let defaults: [String: Any] = ["enabled": true, "delayMs": 0, "caseSensitive": false,
                                                  "bodyEncoding": "utf8", "prewarmed": false]

    /// Drops nulls and values equal to their spec default, and empty optional lists/maps.
    private func normalized(_ value: Any, key: String? = nil) -> Any {
        if let dictionary = value as? [String: Any] {
            var out: [String: Any] = [:]
            for (k, v) in dictionary {
                if v is NSNull { continue }
                if let fallback = Self.defaults[k], (fallback as AnyObject).isEqual(v) { continue }
                let inner = normalized(v, key: k)
                if let list = inner as? [Any], list.isEmpty, ["query", "headers", "details", "attributes"].contains(k),
                   !(k == "headers" && dictionary["type"] as? String == "respond") { continue }
                if let map = inner as? [String: Any], map.isEmpty, ["details", "attributes"].contains(k) { continue }
                out[k] = inner
            }
            return out
        }
        if let list = value as? [Any] { return list.map { normalized($0) } }
        return value
    }

    private func assertEqualJSON(_ a: Any, _ b: Any, _ name: String, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue((normalized(a) as AnyObject).isEqual(normalized(b)), "\(name) changed on round trip\n\(a)\n\(b)",
                      file: file, line: line)
    }

    // MARK: - Documents

    private struct DocumentCase {
        let prefix: String
        let format: String
        /// Decodes the file; returns the number of records read, or nil if the reader rejected the file.
        let roundTrip: (SpecFile, SpecFile) -> Int?
    }

    private func documentCases() -> [DocumentCase] {
        func make<Body: Codable>(_ prefix: String, _ format: String, _ type: Body.Type, count: @escaping (Body) -> Int) -> DocumentCase {
            DocumentCase(prefix: prefix, format: format) { source, target in
                guard case .loaded(let body) = source.readDocument(type) else { return nil }
                XCTAssertTrue(target.writeDocument(body))
                return count(body)
            }
        }
        return [
            make("mock-rules.", "bugeye/mock-rules", MockRulesDocument.self) { $0.rules.count },
            make("web-trail.", "bugeye/web-trail", WebTrailDocument.self) { $0.visits.count },
            make("launch-stats.", "bugeye/launch-stats", LaunchStatsDocument.self) { $0.samples.count },
            make("flags.", "bugeye/flags", FlagsDocument.self) { $0.overrides.count }
        ]
    }

    func testValidDocumentFixturesRoundTrip() throws {
        for testCase in documentCases() {
            for fixture in try fixtures("valid", prefix: testCase.prefix) {
                let directory = makeTempDirectory()
                let source = SpecFile(url: try copy(fixture, into: directory), format: testCase.format)
                let target = SpecFile(url: directory.appendingPathComponent("out.json"), format: testCase.format)
                XCTAssertNotNil(testCase.roundTrip(source, target), "\(fixture.lastPathComponent) was rejected")
                let original = try JSONSerialization.jsonObject(with: Data(contentsOf: fixture))
                let written = try JSONSerialization.jsonObject(with: Data(contentsOf: target.url))
                assertEqualJSON(original, written, fixture.lastPathComponent)
            }
        }
    }

    func testInvalidDocumentFixturesAreRejectedOrSkipped() throws {
        for testCase in documentCases() {
            for fixture in try fixtures("invalid", prefix: testCase.prefix) {
                let directory = makeTempDirectory()
                let source = SpecFile(url: try copy(fixture, into: directory), format: testCase.format)
                let target = SpecFile(url: directory.appendingPathComponent("out.json"), format: testCase.format)
                // nil: the whole document was rejected. 0: it loaded and the bad record was skipped.
                let kept = testCase.roundTrip(source, target)
                XCTAssertTrue(kept == nil || kept == 0, "\(fixture.lastPathComponent) was accepted with \(kept ?? -1) records")
            }
        }
    }

    // MARK: - Crash log (JSON Lines)

    private func readCrashLines(_ file: SpecFile) -> [CrashEntry]? {
        guard case .loaded(let lines) = file.readLines() else { return nil }
        return lines.compactMap { try? SpecJSON.makeDecoder().decode(CrashEntry.self, from: $0) }
    }

    func testValidCrashFixturesRoundTrip() throws {
        for fixture in try fixtures("valid", prefix: "crash-log.") {
            let directory = makeTempDirectory()
            let source = SpecFile(url: try copy(fixture, into: directory), format: "bugeye/crash-log")
            let entries = try XCTUnwrap(readCrashLines(source), fixture.lastPathComponent)
            let target = SpecFile(url: directory.appendingPathComponent("out.jsonl"), format: "bugeye/crash-log")
            let encoded = try entries.map { try SpecJSON.makeEncoder().encode($0) }
            XCTAssertTrue(target.rewrite(lines: encoded))

            func objects(_ url: URL) throws -> [Any] {
                try String(contentsOf: url, encoding: .utf8).split(separator: "\n").map {
                    try JSONSerialization.jsonObject(with: Data($0.utf8))
                }
            }
            assertEqualJSON(try objects(fixture), try objects(target.url), fixture.lastPathComponent)
        }
    }

    func testInvalidCrashFixturesAreRejectedOrSkipped() throws {
        for fixture in try fixtures("invalid", prefix: "crash-log.") {
            let source = SpecFile(url: try copy(fixture, into: makeTempDirectory()), format: "bugeye/crash-log")
            let kept = readCrashLines(source)
            XCTAssertTrue(kept == nil || kept?.isEmpty == true, "\(fixture.lastPathComponent) was accepted")
        }
    }

    // MARK: - Behaviour the fixtures only hint at

    func testCaseAndPrecisionSurviveAFixtureRoundTrip() throws {
        let fixture = try XCTUnwrap(fixtures("valid", prefix: "mock-rules.respond-and-regex").first)
        let source = SpecFile(url: try copy(fixture, into: makeTempDirectory()), format: "bugeye/mock-rules")
        guard case .loaded(let document) = source.readDocument(MockRulesDocument.self) else { return XCTFail() }
        XCTAssertEqual(document.rules.count, 2)
        XCTAssertEqual(document.rules[1].match.url.caseSensitive, true)
        XCTAssertEqual(document.rules[1].enabled, false)
        XCTAssertEqual(document.rules[0].delayMs, 300)
        let encoded = try String(decoding: SpecJSON.makeEncoder().encode(document.rules[0]), as: UTF8.self)
        XCTAssertTrue(encoded.contains("00000028-0000-4000-8000-000000000028"), "ids are written lowercase")
    }
}
