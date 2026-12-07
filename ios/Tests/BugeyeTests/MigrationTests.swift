import XCTest
@testable import Bugeye

final class MigrationTests: XCTestCase {

    private var directory: URL!
    private var legacy: URL!

    override func setUp() {
        super.setUp()
        directory = makeTempDirectory()
        legacy = directory.appendingPathComponent("legacy")
        try? FileManager.default.createDirectory(at: legacy, withIntermediateDirectories: true)
    }

    private func spec(_ name: String) -> URL { directory.appendingPathComponent("Bugeye").appendingPathComponent(name) }
    private func old(_ name: String) -> URL { legacy.appendingPathComponent(name) }
    private func exists(_ url: URL) -> Bool { FileManager.default.fileExists(atPath: url.path) }

    private func json(_ url: URL) throws -> [String: Any] {
        try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
    }

    // MARK: - Crashes

    private let legacyCrashes = """
        {"id":"6A1F9F0E-0000-4000-8000-000000000001","kind":"UNCAUGHT","type":"NSRangeException","message":"boom","threadName":"main","timestamp":1700000000000,"details":{"a":"b"}}
        {"id":"6A1F9F0E-0000-4000-8000-000000000002","kind":"KILLED","type":"Died","timestamp":1700000001000.5,"details":{}}
        {"id":"6A1F9F0E-0000-4000-8000-000000000003","kind":"FREEZE","type":"Hang","timestamp":1700000002000}
        {"id":"6A1F9F0E-0000-4000-8000-000000000004","kind":"MYSTERY","type":"X","timestamp":1700000003000}
        {"torn":
        """

    func testCrashLogMigratesWithHeaderOldestFirstAndMappedKinds() throws {
        try Data(legacyCrashes.utf8).write(to: old("bugeye_exceptions.jsonl"))
        let log = CrashLog(fileURL: spec("crashes.jsonl"), legacyFileURL: old("bugeye_exceptions.jsonl"))
        settle()

        XCTAssertEqual(
            log.records.map(\.kind), [.handledError, .hang, .abnormalExit, .uncaught],
            "newest first; unknown kind becomes handledError")
        XCTAssertEqual(log.records.last?.id.uuidString, "6A1F9F0E-0000-4000-8000-000000000001")
        XCTAssertFalse(exists(old("bugeye_exceptions.jsonl")), "the old file is deleted once the new one is written")
        let lines = try String(contentsOf: spec("crashes.jsonl"), encoding: .utf8).split(separator: "\n")
        XCTAssertEqual(String(lines[0]), #"{"format":"bugeye/crash-log","version":1}"#)
        XCTAssertTrue(lines[1].contains(#""kind":"uncaught""#))
        XCTAssertTrue(lines[1].contains("6a1f9f0e-0000-4000-8000-000000000001"), "lowercase ids")
        XCTAssertEqual(lines.count, 5)
    }

    func testCrashMigrationIsIdempotent() throws {
        try Data(legacyCrashes.utf8).write(to: old("bugeye_exceptions.jsonl"))
        _ = CrashLog(fileURL: spec("crashes.jsonl"), legacyFileURL: old("bugeye_exceptions.jsonl"))
        settle()
        let first = try Data(contentsOf: spec("crashes.jsonl"))

        try Data(#"{"id":"6A1F9F0E-0000-4000-8000-0000000000FF","kind":"UNCAUGHT","type":"Stray","timestamp":1}"#.utf8)
            .write(to: old("bugeye_exceptions.jsonl"))
        let again = CrashLog(fileURL: spec("crashes.jsonl"), legacyFileURL: old("bugeye_exceptions.jsonl"))
        settle()
        XCTAssertEqual(try Data(contentsOf: spec("crashes.jsonl")), first)
        XCTAssertEqual(again.records.count, 4)
    }

    func testAnUnconvertibleCrashFileStaysInPlace() throws {
        try Data("garbage\nmore garbage\n".utf8).write(to: old("bugeye_exceptions.jsonl"))
        let log = CrashLog(fileURL: spec("crashes.jsonl"), legacyFileURL: old("bugeye_exceptions.jsonl"))
        settle()
        XCTAssertTrue(log.records.isEmpty)
        XCTAssertTrue(exists(old("bugeye_exceptions.jsonl")))
        XCTAssertFalse(exists(spec("crashes.jsonl")))
    }

    func testAFailedWriteLeavesTheLegacyCrashFile() throws {
        try Data(legacyCrashes.utf8).write(to: old("bugeye_exceptions.jsonl"))
        let failing = SpecFile(
            url: spec("crashes.jsonl"), format: "bugeye/crash-log",
            fileSystem: SpecFileSystem(
                writeTemp: SpecFileSystem.live.writeTemp, replace: { _, _ in throw CocoaError(.fileWriteUnknown) }))
        LegacyMigration.migrateCrashes(from: old("bugeye_exceptions.jsonl"), to: failing)
        XCTAssertTrue(exists(old("bugeye_exceptions.jsonl")), "conversion failed, so the legacy data is untouched")
        XCTAssertFalse(exists(spec("crashes.jsonl")))
    }

    // MARK: - Mock rules

    private func legacyRulesData() throws -> Data {
        let rules: [[String: Any]] = [
            [
                "id": "6A1F9F0E-0000-4000-8000-0000000000A1", "name": "Config", "enabled": true, "method": "GET",
                "pattern": " /config ", "isRegex": false, "latencyMs": 250,
                "action": ["mock": ["statusCode": 503, "contentType": "text/plain", "body": "down"]]
            ],
            [
                "id": "6A1F9F0E-0000-4000-8000-0000000000A2", "name": "Items", "enabled": false,
                "pattern": "/items/\\d+$", "isRegex": true, "latencyMs": 0, "action": ["fail": [:]],
                "failureMessage": "Server is down"
            ],
            [
                "id": "6A1F9F0E-0000-4000-8000-0000000000A3", "name": "Slow", "pattern": "/slow", "isRegex": false,
                "latencyMs": 3000, "method": "", "action": ["fail": [:]]
            ],
            [
                "id": "6A1F9F0E-0000-4000-8000-0000000000A4", "name": "Through", "pattern": "/x", "isRegex": false,
                "latencyMs": 1, "action": ["passthrough": [:]]
            ]
        ]
        return try JSONSerialization.data(withJSONObject: rules)
    }

    func testMockRulesMigrateFromUserDefaultsToTheSpecShape() throws {
        let defaults = makeDefaults()
        defaults.set(try legacyRulesData(), forKey: "bugeye.mockRules")
        let book = MockBook(fileURL: spec("mock-rules.json"), legacyDefaults: defaults)
        settle()

        XCTAssertEqual(book.rules.map(\.name), ["Config", "Items", "Slow", "Through"])
        XCTAssertNil(defaults.data(forKey: "bugeye.mockRules"), "the old key is removed")
        let config = book.rules[0]
        XCTAssertEqual(config.match.url, .init(type: .contains, value: "/config"))
        XCTAssertEqual(config.match.method, "GET")
        XCTAssertEqual(
            config.action,
            .respond(status: 503, headers: [MockHeader(name: "Content-Type", value: "text/plain")], body: "down"))
        XCTAssertEqual(config.delayMs, 250)
        XCTAssertEqual(book.rules[1].match.url.type, .regex)
        XCTAssertEqual(book.rules[1].action, .fail(error: .custom, message: "Server is down"))
        XCTAssertFalse(book.rules[1].enabled)
        XCTAssertEqual(book.rules[2].action, .fail(error: .connectionLost, message: nil))
        XCTAssertNil(book.rules[2].match.method, "an empty method meant any")
        XCTAssertEqual(book.rules[3].action, .passthrough)

        let onDisk = try json(spec("mock-rules.json"))
        XCTAssertEqual(onDisk["format"] as? String, "bugeye/mock-rules")
        let first = try XCTUnwrap((onDisk["rules"] as? [[String: Any]])?.first)
        XCTAssertEqual(first["id"] as? String, "6a1f9f0e-0000-4000-8000-0000000000a1")
    }

    func testMockMigrationIsIdempotent() throws {
        let defaults = makeDefaults()
        defaults.set(try legacyRulesData(), forKey: "bugeye.mockRules")
        _ = MockBook(fileURL: spec("mock-rules.json"), legacyDefaults: defaults)
        settle()
        let first = try Data(contentsOf: spec("mock-rules.json"))
        let again = MockBook(fileURL: spec("mock-rules.json"), legacyDefaults: defaults)
        settle()
        XCTAssertEqual(try Data(contentsOf: spec("mock-rules.json")), first)
        XCTAssertEqual(again.rules.count, 4)
    }

    func testUnparseableLegacyRulesStayInUserDefaults() {
        let defaults = makeDefaults()
        defaults.set(Data("not json".utf8), forKey: "bugeye.mockRules")
        let book = MockBook(fileURL: spec("mock-rules.json"), legacyDefaults: defaults)
        settle()
        XCTAssertTrue(book.rules.isEmpty)
        XCTAssertNotNil(defaults.data(forKey: "bugeye.mockRules"))
        XCTAssertFalse(exists(spec("mock-rules.json")))
    }

    // MARK: - Flags

    func testFlagsMigrateFromUserDefaults() throws {
        let defaults = makeDefaults()
        defaults.set(true, forKey: "bugeye.flag.new_checkout")
        defaults.set(false, forKey: "bugeye.flag.dark_mode_v2")
        defaults.set("keep", forKey: "unrelated")
        let board = FlagBoard(fileURL: spec("flags.json"), legacyDefaults: defaults)
        settle()

        XCTAssertTrue(board.isEnabled("new_checkout"))
        XCTAssertFalse(board.isEnabled("dark_mode_v2"))
        XCTAssertNil(defaults.object(forKey: "bugeye.flag.new_checkout"))
        XCTAssertNil(defaults.object(forKey: "bugeye.flag.dark_mode_v2"))
        XCTAssertEqual(defaults.string(forKey: "unrelated"), "keep")
        XCTAssertEqual(
            try json(spec("flags.json"))["overrides"] as? [String: Bool], ["new_checkout": true, "dark_mode_v2": false])

        defaults.set(false, forKey: "bugeye.flag.new_checkout")
        let again = FlagBoard(fileURL: spec("flags.json"), legacyDefaults: defaults)
        settle()
        XCTAssertTrue(again.isEnabled("new_checkout"))
    }

    // MARK: - Web trail

    private let legacyTrail = """
        [{"id":"6A1F9F0E-0000-4000-8000-000000000011","startedAt":1700000000000,
          "requestedURL":"https://a.test/start?token=SECRET-TOKEN&x=1","authToken":"legacy-secret-jwt","title":"Old",
          "localStorage":[
            {"operation":"set","key":"theme","value":"dark","timestamp":1700000000100},
            {"operation":"set","key":"access_token","value":"stored-secret","timestamp":1700000000200},
            {"operation":"set","key":"currentUser","value":"{\\"id\\":7,\\"refreshToken\\":\\"nested-secret\\"}","timestamp":1700000000300},
            {"operation":"remove","key":"theme","value":"leftover","timestamp":1700000000400},
            {"operation":"clear","key":"localStorage.clear()","timestamp":1700000000500}],
          "navigations":[
            {"url":"https://a.test/start?token=SECRET-TOKEN","phase":"requested","timestamp":1700000000000},
            {"url":"https://b.test/","phase":"openedInSafari","timestamp":1700000000900}]},
         {"broken":true}]
        """

    func testWebTrailMigratesScrubbedAndInSpecShape() throws {
        try Data(legacyTrail.utf8).write(to: old("bugeye_webviews.json"))
        let trail = WebTrail(fileURL: spec("web-trail.json"), legacyFileURL: old("bugeye_webviews.json"))
        settle()

        XCTAssertEqual(trail.sessions.count, 1)
        XCTAssertFalse(exists(old("bugeye_webviews.json")), "the file that held tokens is gone")
        let text = try String(contentsOf: spec("web-trail.json"), encoding: .utf8)
        for secret in [
            "SECRET-TOKEN", "legacy-secret-jwt", "stored-secret", "nested-secret", "leftover", "localStorage.clear()"
        ] {
            XCTAssertFalse(text.contains(secret), "\(secret) survived the migration")
        }
        let visit = try XCTUnwrap((json(spec("web-trail.json"))["visits"] as? [[String: Any]])?.first)
        XCTAssertEqual(visit["requestedUrl"] as? String, "https://a.test/start?token=••••&x=1")
        let storage = try XCTUnwrap(visit["storage"] as? [[String: Any]])
        XCTAssertEqual(storage.map { $0["op"] as? String }, ["set", "set", "set", "remove", "clear"])
        XCTAssertEqual(storage[0]["value"] as? String, "dark")
        XCTAssertEqual(storage[1]["value"] as? String, "••••")
        XCTAssertEqual(storage[2]["value"] as? String, #"{"id":7,"refreshToken":"••••"}"#)
        XCTAssertNil(storage[3]["value"])
        XCTAssertNil(storage[4]["key"])
        let phases = (visit["navigations"] as? [[String: Any]])?.map { $0["phase"] as? String }
        XCTAssertEqual(phases, ["started", "openedExternally"])
    }

    func testWebTrailMigrationIsIdempotent() throws {
        try Data(legacyTrail.utf8).write(to: old("bugeye_webviews.json"))
        _ = WebTrail(fileURL: spec("web-trail.json"), legacyFileURL: old("bugeye_webviews.json"))
        settle()
        let first = try Data(contentsOf: spec("web-trail.json"))
        _ = WebTrail(fileURL: spec("web-trail.json"), legacyFileURL: old("bugeye_webviews.json"))
        settle()
        XCTAssertEqual(try Data(contentsOf: spec("web-trail.json")), first)
    }

    func testAnUnconvertibleWebTrailStaysInPlace() throws {
        try Data("not json at all".utf8).write(to: old("bugeye_webviews.json"))
        _ = WebTrail(fileURL: spec("web-trail.json"), legacyFileURL: old("bugeye_webviews.json"))
        settle()
        XCTAssertTrue(exists(old("bugeye_webviews.json")))
        XCTAssertFalse(exists(spec("web-trail.json")))
    }

    func testLegacyWebTrailIsDeletedOnEveryStartOnceTheNewFileExists() throws {
        try Data(legacyTrail.utf8).write(to: old("bugeye_webviews.json"))
        _ = WebTrail(fileURL: spec("web-trail.json"), legacyFileURL: old("bugeye_webviews.json"))
        settle()
        XCTAssertTrue(exists(spec("web-trail.json")))

        // An earlier delete failed, or an old build wrote the token file again.
        try Data(legacyTrail.utf8).write(to: old("bugeye_webviews.json"))
        let trail = WebTrail(fileURL: spec("web-trail.json"), legacyFileURL: old("bugeye_webviews.json"))
        settle()
        XCTAssertFalse(exists(old("bugeye_webviews.json")), "deleted even though nothing needed converting")
        XCTAssertEqual(trail.sessions.count, 1, "the spec file is untouched")
    }

    // MARK: - Launch stats

    func testLaunchStatsMigrateToAFlatOldestFirstList() throws {
        let legacyStats = """
            {"COLD_START":[{"durationMs":900,"timestamp":1700000002000,"prewarmed":true},{"durationMs":800,"timestamp":1700000000000,"prewarmed":false}],
             "FULLY_DRAWN":[{"durationMs":2400,"timestamp":1700000001000,"prewarmed":false}],
             "WARM_START":[{"durationMs":600,"timestamp":1700000003000,"prewarmed":false}]}
            """
        try Data(legacyStats.utf8).write(to: old("bugeye_benchmarks.json"))
        let stats = LaunchStats(fileURL: spec("launch-stats.json"), legacyFileURL: old("bugeye_benchmarks.json"))
        settle()

        XCTAssertEqual(stats.samples[.coldStart]?.map(\.durationMs), [900, 800], "newest first in memory")
        XCTAssertEqual(stats.samples[.coldStart]?.first?.prewarmed, true)
        XCTAssertFalse(exists(old("bugeye_benchmarks.json")))
        let samples = try XCTUnwrap(json(spec("launch-stats.json"))["samples"] as? [[String: Any]])
        XCTAssertEqual(samples.map { $0["metric"] as? String }, ["coldStart", "fullyDrawn", "coldStart", "warmStart"])
        XCTAssertEqual(
            samples.map { $0["timestamp"] as? Int }, [1700000000000, 1700000001000, 1700000002000, 1700000003000])
    }

    func testAnUnconvertibleLaunchFileStaysInPlace() throws {
        try Data("[1,2,3]".utf8).write(to: old("bugeye_benchmarks.json"))
        _ = LaunchStats(fileURL: spec("launch-stats.json"), legacyFileURL: old("bugeye_benchmarks.json"))
        settle()
        XCTAssertTrue(exists(old("bugeye_benchmarks.json")))
    }

    // MARK: - Exit watch session

    func testTheSessionMarkerMigratesToSessionState() throws {
        var marker = ExitMarker(
            startedAt: Date(timeIntervalSince1970: 1_700_000_000),
            lastUpdate: Date(timeIntervalSince1970: 1_700_000_300), build: "9")
        marker.inForeground = true
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .millisecondsSince1970
        try encoder.encode(marker).write(to: old("bugeye_session.json"))

        let target = SpecFile(url: spec("session-state.json"), format: "bugeye/session-state")
        LegacyMigration.migrateSessionState(from: old("bugeye_session.json"), to: target)

        XCTAssertFalse(exists(old("bugeye_session.json")))
        guard case .loaded(let document) = target.readDocument(SessionStateDocument.self) else { return XCTFail() }
        XCTAssertEqual(document.marker, marker)
    }

    // MARK: - UI preferences

    func testBubblePositionMovesOutOfStandardDefaults() {
        let standard = makeDefaults()
        let suite = makeDefaults()
        standard.set("{10, 20}", forKey: "bugeye.bubbleCenter")
        LegacyMigration.migratePreferences(keys: ["bugeye.bubbleCenter"], from: standard, to: suite)
        XCTAssertEqual(suite.string(forKey: "bugeye.bubbleCenter"), "{10, 20}")
        XCTAssertNil(standard.object(forKey: "bugeye.bubbleCenter"))
        LegacyMigration.migratePreferences(keys: ["bugeye.bubbleCenter"], from: standard, to: suite)
        XCTAssertEqual(suite.string(forKey: "bugeye.bubbleCenter"), "{10, 20}")
    }
}
