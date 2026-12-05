import XCTest
import Combine
import UIKit
@testable import Bugeye

/// Storage robustness: edits that outlive a slow load, files that cannot be read, content this build
/// does not understand, coalesced writes, and the release guard on the public facade.
final class StorageRobustnessTests: XCTestCase {

    override func setUp() {
        super.setUp()
        BugeyeHub.resetForTesting()
    }

    override func tearDown() {
        SpecFile.accessObserver = nil
        BugeyeHub.resetForTesting()
        super.tearDown()
    }

    // MARK: - Helpers

    /// Keeps the I/O queue busy until the returned closure is called.
    private func blockIOQueue() -> () -> Void {
        let gate = DispatchSemaphore(value: 0)
        let started = DispatchSemaphore(value: 0)
        BugeyeStorage.ioQueue.async {
            started.signal()
            gate.wait()
        }
        started.wait()
        return { gate.signal() }
    }

    private func rule(_ id: String, _ name: String, action: String = #"{"type":"passthrough"}"#,
                      urlType: String = "contains", extra: String = "") -> String {
        #"{"id":"\#(id)","name":"\#(name)","match":{"url":{"type":"\#(urlType)","value":"/\#(name)"}},"action":\#(action)\#(extra)}"#
    }

    private func mockFile(_ rules: [String], extra: String = "") -> String {
        #"{"format":"bugeye/mock-rules","version":1,\#(extra)"rules":[\#(rules.joined(separator: ","))]}"#
    }

    private let idA = "00000001-0000-4000-8000-000000000001"
    private let idB = "00000002-0000-4000-8000-000000000002"
    private let idC = "00000003-0000-4000-8000-000000000003"

    private func write(_ text: String, to url: URL) throws {
        try Data(text.utf8).write(to: url)
    }

    private func names(inMockFile url: URL) throws -> [String] {
        let file = SpecFile(url: url, format: "bugeye/mock-rules")
        guard case .loaded(let document) = file.readDocument(MockRulesDocument.self) else { throw CocoaError(.fileReadCorruptFile) }
        return document.rules.map(\.name)
    }

    private func newRule(_ name: String) -> MockRule {
        MockRule(name: name, url: .init(value: "/\(name)"), action: .passthrough)
    }

    private func countWrites(to url: URL, _ body: () -> Void) -> Int {
        let lock = NSLock()
        var writes = 0
        SpecFile.accessObserver = { observed in
            lock.lock(); defer { lock.unlock() }
            if observed == url { writes += 1 }
        }
        body()
        SpecFile.accessObserver = nil
        lock.lock(); defer { lock.unlock() }
        return writes
    }

    // MARK: - Release guard on the facade

    func testARefusedBuildTouchesNoStoreAndNoDisk() {
        BugeyeHub.environmentProvider = {
            BuildEnvironment(isSimulator: false, hasEmbeddedProvisioningProfile: false, receiptFileName: "receipt")
        }
        XCTAssertFalse(BugeyeHub.isAllowedInThisBuild)
        let crashesBefore = CrashLog.shared.records.count
        let eventsBefore = EventLog.shared.records.count
        let linksBefore = BugeyeConfig.shared.links
        settle()

        let lock = NSLock()
        var accessed: [URL] = []
        SpecFile.accessObserver = { url in lock.lock(); accessed.append(url); lock.unlock() }

        Bugeye.registerFlags([Flag(key: "f", title: "F", defaultValue: true)])
        XCTAssertTrue(Bugeye.isEnabled("f"), "the registered default")
        Bugeye.setFlag("f", enabled: false)
        XCTAssertTrue(Bugeye.isEnabled("f"), "setFlag did nothing")
        XCTAssertFalse(Bugeye.isEnabled("never-registered"))
        Bugeye.logCrash(type: "T", message: "m")
        Bugeye.logCrash(NSError(domain: "d", code: 1))
        Bugeye.logBreadcrumb("b")
        Bugeye.logEvent("e")
        Bugeye.logSdkEvent(sdk: "S", name: "n")
        Bugeye.setGlobalProperties(["a": 1])
        Bugeye.setLinks([DevLink(title: "t", url: "app://x")])
        Bugeye.setProbeHosts(["example.test"])
        Bugeye.markFullyDrawn()
        Bugeye.close()
        settle()
        BugeyeStorage.flushCritical()

        lock.lock(); defer { lock.unlock() }
        XCTAssertEqual(accessed, [], "no file was read or written")
        XCTAssertEqual(CrashLog.shared.records.count, crashesBefore)
        XCTAssertEqual(EventLog.shared.records.count, eventsBefore)
        XCTAssertEqual(BugeyeConfig.shared.links, linksBefore)
        XCTAssertFalse(FlagBoard.shared.flags.contains { $0.key == "f" })
    }

    func testTheGuardResultIsCachedButTheOverrideStillApplies() {
        var asked = 0
        BugeyeHub.environmentProvider = {
            asked += 1
            return BuildEnvironment(isSimulator: false, hasEmbeddedProvisioningProfile: false, receiptFileName: "receipt")
        }
        let previous = BugeyeConfig.shared.allowsAppStoreBuilds
        defer { BugeyeConfig.shared.allowsAppStoreBuilds = previous }
        for _ in 0..<5 { _ = BugeyeHub.isAllowedInThisBuild }
        XCTAssertEqual(asked, 1)
        BugeyeConfig.shared.allowsAppStoreBuilds = true
        XCTAssertTrue(BugeyeHub.isAllowedInThisBuild)
        XCTAssertEqual(asked, 1)
    }

    // MARK: - Edits outlive a slow load

    func testAnEditMadeWhileTheLoadIsStuckKeepsTheOldRules() throws {
        let url = makeTempDirectory().appendingPathComponent("mock-rules.json")
        try write(mockFile([rule(idA, "a"), rule(idB, "b")]), to: url)

        let unblock = blockIOQueue()
        let book = MockBook(fileURL: url)
        book.upsert(newRule("new"))
        Thread.sleep(forTimeInterval: 1.3)   // longer than the bounded wait a reader gives up after
        unblock()
        settle()

        XCTAssertEqual(book.rules.map(\.name), ["a", "b", "new"])
        XCTAssertEqual(try names(inMockFile: url), ["a", "b", "new"])
    }

    func testAnEditMadeWhileTheLoadIsStuckKeepsTheOldFlags() throws {
        let url = makeTempDirectory().appendingPathComponent("flags.json")
        try write(#"{"format":"bugeye/flags","version":1,"overrides":{"old":true}}"#, to: url)

        let unblock = blockIOQueue()
        let board = FlagBoard(fileURL: url)
        board.set("new", enabled: true)
        Thread.sleep(forTimeInterval: 1.3)
        unblock()
        settle()

        XCTAssertTrue(board.isEnabled("old"))
        XCTAssertTrue(board.isEnabled("new"))
        XCTAssertEqual(board.currentOverrides, ["old": true, "new": true])
        let object = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
        XCTAssertEqual(object["overrides"] as? [String: Bool], ["old": true, "new": true])
    }

    func testAfterTheLoadAnEditIsSeenAtOnceEvenWhenTheQueueIsBusy() throws {
        let url = makeTempDirectory().appendingPathComponent("flags.json")
        let board = FlagBoard(fileURL: url)
        settle()
        let unblock = blockIOQueue()
        board.set("a", enabled: true)
        XCTAssertTrue(board.isEnabled("a"), "readers do not wait for the write")
        unblock()
        settle()
        let object = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
        XCTAssertEqual(object["overrides"] as? [String: Bool], ["a": true])
    }

    func testEditsKeepTheirOrderAcrossTheLoad() throws {
        let url = makeTempDirectory().appendingPathComponent("mock-rules.json")
        try write(mockFile([rule(idA, "a")]), to: url)
        let unblock = blockIOQueue()
        let book = MockBook(fileURL: url)
        book.upsert(newRule("first"))
        unblock()
        book.upsert(newRule("second"))   // may land before or after the load finishes
        settle()
        XCTAssertEqual(book.rules.map(\.name), ["a", "first", "second"])
        XCTAssertEqual(try names(inMockFile: url), ["a", "first", "second"])
    }

    // MARK: - A failed read is not "no such file"

    private func fileSystem(reading: @escaping (URL) throws -> Data) -> SpecFileSystem {
        SpecFileSystem(writeTemp: SpecFileSystem.live.writeTemp, replace: SpecFileSystem.live.replace, read: reading)
    }

    func testAReadThatFailsMakesTheFileReadOnlyAndUntouched() throws {
        let directory = makeTempDirectory()
        let url = directory.appendingPathComponent("x.json")
        let original = #"{"format":"bugeye/test","version":1,"items":["keep"]}"#
        try write(original, to: url)
        let file = SpecFile(url: url, format: "bugeye/test",
                            fileSystem: fileSystem { _ in throw CocoaError(.fileReadNoPermission) })

        guard case .unreadable = file.readDocument(StubBody.self) else { return XCTFail() }
        XCTAssertEqual(file.readOnlyReason, .unreadable)
        XCTAssertFalse(file.writeDocument(StubBody(items: ["mine"])))
        XCTAssertEqual(try String(contentsOf: url, encoding: .utf8), original)
        XCTAssertEqual(try FileManager.default.contentsOfDirectory(atPath: directory.path), ["x.json"], "not renamed aside either")
    }

    func testAWriterThatNeverReadRefusesWhenTheReadFails() throws {
        let url = makeTempDirectory().appendingPathComponent("x.json")
        try write(#"{"format":"bugeye/test","version":1,"items":["keep"]}"#, to: url)
        let file = SpecFile(url: url, format: "bugeye/test",
                            fileSystem: fileSystem { _ in throw POSIXError(.EIO) })
        XCTAssertFalse(file.writeDocument(StubBody(items: ["mine"])))
        XCTAssertEqual(file.readOnlyReason, .unreadable)
    }

    func testNoSuchFileIsAnEmptyStoreNotAnError() {
        for error in [CocoaError(.fileReadNoSuchFile) as Error, POSIXError(.ENOENT),
                      NSError(domain: NSCocoaErrorDomain, code: CocoaError.fileReadNoSuchFile.rawValue,
                              userInfo: [NSUnderlyingErrorKey: NSError(domain: NSPOSIXErrorDomain, code: Int(ENOENT))])] {
            let url = makeTempDirectory().appendingPathComponent("x.json")
            let file = SpecFile(url: url, format: "bugeye/test", fileSystem: fileSystem { _ in throw error })
            guard case .missing = file.readDocument(StubBody.self) else { return XCTFail("\(error)") }
            XCTAssertNil(file.readOnlyReason)
        }
    }

    private struct StubBody: Codable, Equatable { var items: [String] }

    func testAnUnreadableCrashLogIsRetriedWhenProtectedDataBecomesAvailable() throws {
        let url = makeTempDirectory().appendingPathComponent("crashes.jsonl")
        let header = #"{"format":"bugeye/crash-log","version":1}"#
        let one = #"{"id":"00000001-0000-4000-8000-000000000001","timestamp":1764900000001,"kind":"uncaught","type":"One"}"#
        let original = "\(header)\n\(one)\n"
        try write(original, to: url)
        try FileManager.default.setAttributes([.posixPermissions: 0], ofItemAtPath: url.path)
        defer { try? FileManager.default.setAttributes([.posixPermissions: 0o644], ofItemAtPath: url.path) }

        let log = CrashLog(fileURL: url)
        log.record(CrashEntry(kind: .breadcrumb, type: "Breadcrumb", message: "while locked", stackTrace: nil,
                              threadName: nil, timestamp: Date()))
        settle()
        XCTAssertEqual(log.readOnlyReason, .unreadable)
        XCTAssertEqual(log.records.map(\.type), ["Breadcrumb"], "kept in memory")
        try FileManager.default.setAttributes([.posixPermissions: 0o644], ofItemAtPath: url.path)
        XCTAssertEqual(try String(contentsOf: url, encoding: .utf8), original, "nothing was written meanwhile")

        NotificationCenter.default.post(name: UIApplication.protectedDataDidBecomeAvailableNotification, object: nil)
        settle()
        XCTAssertNil(log.readOnlyReason)
        XCTAssertEqual(log.records.map(\.type), ["Breadcrumb", "One"])
        let text = try String(contentsOf: url, encoding: .utf8)
        XCTAssertTrue(text.contains(#""type":"One""#) && text.contains("while locked"), "old and new are both on disk")
    }

    func testAnUnreadableFlagFileKeepsEditsAndReplaysThemAfterTheRetry() throws {
        let url = makeTempDirectory().appendingPathComponent("flags.json")
        try write(#"{"format":"bugeye/flags","version":1,"overrides":{"old":true}}"#, to: url)
        try FileManager.default.setAttributes([.posixPermissions: 0], ofItemAtPath: url.path)
        defer { try? FileManager.default.setAttributes([.posixPermissions: 0o644], ofItemAtPath: url.path) }

        let board = FlagBoard(fileURL: url)
        settle()
        XCTAssertEqual(board.readOnlyReason, .unreadable)
        board.set("new", enabled: true)
        settle()
        XCTAssertTrue(board.isEnabled("new"), "the edit works in memory")

        try FileManager.default.setAttributes([.posixPermissions: 0o644], ofItemAtPath: url.path)
        NotificationCenter.default.post(name: UIApplication.protectedDataDidBecomeAvailableNotification, object: nil)
        settle()
        XCTAssertNil(board.readOnlyReason)
        XCTAssertEqual(board.currentOverrides, ["old": true, "new": true])
        let object = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
        XCTAssertEqual(object["overrides"] as? [String: Bool], ["old": true, "new": true])
    }

    // MARK: - Content this build does not understand

    func testARuleWithAnUnknownActionTypeMakesTheRulesReadOnlyAndTheFileUntouched() throws {
        let url = makeTempDirectory().appendingPathComponent("mock-rules.json")
        let text = mockFile([rule(idA, "a"), rule(idB, "scripted", action: #"{"type":"script","code":"x"}"#)])
        try write(text, to: url)
        let book = MockBook(fileURL: url)
        settle()

        XCTAssertEqual(book.rules.map(\.name), ["a"], "what is understood is used")
        XCTAssertEqual(book.readOnlyReason, .notUnderstood)
        book.upsert(newRule("mine"))
        book.setEnabled(false, for: UUID(uuidString: idA)!)
        settle()
        XCTAssertEqual(book.rules.map(\.name), ["a", "mine"], "edits still work for this run")
        XCTAssertEqual(try String(contentsOf: url, encoding: .utf8), text, "the file is never rewritten")
    }

    func testAnUnknownMatchTypeAndAnUnknownKeyAlsoMakeTheRulesReadOnly() throws {
        for (label, text) in [
            ("match type", mockFile([rule(idA, "a"), rule(idB, "globbed", urlType: "glob")])),
            ("key on a rule", mockFile([rule(idA, "a", extra: #","description":"new field""#)])),
            ("key on the action", mockFile([rule(idA, "a", action: #"{"type":"passthrough","note":1}"#)])),
            ("key on the document", mockFile([rule(idA, "a")], extra: #""generator":"newer","#))
        ] {
            let url = makeTempDirectory().appendingPathComponent("mock-rules.json")
            try write(text, to: url)
            let book = MockBook(fileURL: url)
            settle()
            XCTAssertEqual(book.readOnlyReason, .notUnderstood, label)
            book.upsert(newRule("mine"))
            settle()
            XCTAssertEqual(try String(contentsOf: url, encoding: .utf8), text, label)
        }
    }

    func testACorruptRuleIsSkippedAndDroppedOnTheNextRewrite() throws {
        let url = makeTempDirectory().appendingPathComponent("mock-rules.json")
        try write(mockFile([rule(idA, "a"), #"{"id":"\#(idB)","match":{"url":{"type":"contains","value":"/x"}},"action":{"type":"passthrough"}}"#,
                            "17"]), to: url)
        let book = MockBook(fileURL: url)
        settle()
        XCTAssertEqual(book.rules.map(\.name), ["a"])
        XCTAssertNil(book.readOnlyReason, "corruption is not newer content")
        book.upsert(newRule("mine"))
        settle()
        XCTAssertEqual(try names(inMockFile: url), ["a", "mine"])
    }

    func testDefaultsNullsAndUppercaseIdsAreNotUnknownContent() throws {
        let url = makeTempDirectory().appendingPathComponent("mock-rules.json")
        let explicit = #"{"id":"0000000A-0000-4000-8000-00000000000A","name":"a","enabled":true,"delayMs":0,"match":{"method":null,"url":{"type":"contains","value":"/a","caseSensitive":false},"query":[],"headers":[]},"action":{"type":"respond","status":200,"headers":[],"body":"","bodyEncoding":"utf8"}}"#
        try write(mockFile([explicit]), to: url)
        let book = MockBook(fileURL: url)
        settle()
        XCTAssertEqual(book.rules.count, 1)
        XCTAssertNil(book.readOnlyReason)
    }

    func testEveryValidDocumentFixtureIsFullyUnderstood() throws {
        let fixtures = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("spec/fixtures/valid")
        func check<Body: Decodable>(_ prefix: String, _ format: String, _ type: Body.Type) throws {
            let found = try FileManager.default.contentsOfDirectory(at: fixtures, includingPropertiesForKeys: nil)
                .filter { $0.lastPathComponent.hasPrefix(prefix) }
            XCTAssertFalse(found.isEmpty, prefix)
            for fixture in found {
                let copy = makeTempDirectory().appendingPathComponent(fixture.lastPathComponent)
                try FileManager.default.copyItem(at: fixture, to: copy)
                let file = SpecFile(url: copy, format: format)
                guard case .loaded = file.readDocument(type) else { return XCTFail(fixture.lastPathComponent) }
                XCTAssertNil(file.readOnlyReason, fixture.lastPathComponent)
            }
        }
        try check("flags.", "bugeye/flags", FlagsDocument.self)
        try check("web-trail.", "bugeye/web-trail", WebTrailDocument.self)
        try check("launch-stats.", "bugeye/launch-stats", LaunchStatsDocument.self)
    }

    func testEveryValidMockRulesFixtureIsFullyUnderstood() throws {
        let fixtures = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("spec/fixtures/valid")
        let found = try FileManager.default.contentsOfDirectory(at: fixtures, includingPropertiesForKeys: nil)
            .filter { $0.lastPathComponent.hasPrefix("mock-rules.") }
        XCTAssertFalse(found.isEmpty)
        for fixture in found {
            let copy = makeTempDirectory().appendingPathComponent("mock-rules.json")
            try FileManager.default.copyItem(at: fixture, to: copy)
            let book = MockBook(fileURL: copy)
            settle()
            XCTAssertNil(book.readOnlyReason, fixture.lastPathComponent)
        }
    }

    func testAnUnknownKeyMakesFlagsReadOnly() throws {
        let text = #"{"format":"bugeye/flags","version":1,"overrides":{"a":true},"extra":1}"#
        let url = makeTempDirectory().appendingPathComponent("flags.json")
        try write(text, to: url)
        let board = FlagBoard(fileURL: url)
        settle()
        XCTAssertTrue(board.isEnabled("a"))
        XCTAssertEqual(board.readOnlyReason, .notUnderstood)
        board.set("c", enabled: true)
        settle()
        XCTAssertEqual(try String(contentsOf: url, encoding: .utf8), text)
    }

    func testANonBooleanOverrideIsABadRecordSkippedAndDroppedOnTheNextWrite() throws {
        let url = makeTempDirectory().appendingPathComponent("flags.json")
        try write(#"{"format":"bugeye/flags","version":1,"overrides":{"a":true,"b":"yes","n":1,"z":null}}"#, to: url)
        let board = FlagBoard(fileURL: url)
        settle()
        XCTAssertNil(board.readOnlyReason)
        XCTAssertTrue(board.isEnabled("a"))
        XCTAssertFalse(board.isEnabled("b"))
        board.set("c", enabled: true)
        settle()
        let written = try String(contentsOf: url, encoding: .utf8)
        let overrides = try XCTUnwrap((try JSONSerialization.jsonObject(with: Data(written.utf8)) as? [String: Any])?["overrides"] as? [String: Bool])
        XCTAssertEqual(overrides, ["a": true, "c": true])
    }

    func testAnUnknownNavigationPhaseMakesTheWebTrailReadOnly() throws {
        let url = makeTempDirectory().appendingPathComponent("web-trail.json")
        let text = #"""
        {"format":"bugeye/web-trail","version":1,"visits":[
         {"id":"00000001-0000-4000-8000-000000000001","startedAt":1700000000000,"requestedUrl":"https://a.test","navigations":[],"storage":[]},
         {"id":"00000002-0000-4000-8000-000000000002","startedAt":1700000001000,"requestedUrl":"https://b.test",
          "navigations":[{"url":"https://b.test","phase":"teleported","timestamp":1700000001000}],"storage":[]}]}
        """#
        try write(text, to: url)
        let trail = WebTrail(fileURL: url)
        settle()
        XCTAssertEqual(trail.sessions.map(\.requestedURL), ["https://a.test"])
        XCTAssertEqual(trail.readOnlyReason, .notUnderstood)
        _ = trail.startSession(requestedURL: URL(string: "https://c.test")!, authToken: nil)
        trail.flush()
        XCTAssertEqual(try String(contentsOf: url, encoding: .utf8), text)
    }

    func testAnUnknownKeyOnALaunchSampleMakesLaunchStatsReadOnly() throws {
        let url = makeTempDirectory().appendingPathComponent("launch-stats.json")
        let text = #"{"format":"bugeye/launch-stats","version":1,"samples":[{"metric":"coldStart","durationMs":900,"timestamp":1800000000000,"unit":"ms"}]}"#
        try write(text, to: url)
        let stats = LaunchStats(fileURL: url)
        settle()
        XCTAssertEqual(stats.samples[.coldStart]?.first?.durationMs, 900)
        XCTAssertEqual(stats.readOnlyReason, .notUnderstood)
        stats.add(.hotStart, durationMs: 5)
        stats.flush()
        XCTAssertEqual(try String(contentsOf: url, encoding: .utf8), text)
    }

    func testTheCrashLogTrimCopiesEveryKeptLineByteForByte() throws {
        let url = makeTempDirectory().appendingPathComponent("crashes.jsonl")
        func crumb(_ index: Int) -> String {
            let id = String(format: "%08x-0000-4000-8000-%012x", index, index)
            return #"{"id":"\#(id)","kind":"breadcrumb","message":"c\#(index)","timestamp":\#(1_764_900_000_000 + index),"type":"Breadcrumb"}"#
        }
        let odd = #"{ "id" : "0000ff01-0000-4000-8000-00000000ff01", "timestamp": 1764900009001, "kind": "handledError", "type": "Odd", "extra": {"a": 1} }"#
        let future = #"{"id":"0000ff02-0000-4000-8000-00000000ff02","timestamp":1764900009002,"kind":"telepathy","type":"Future","extra":true}"#
        let corrupt = "this line is not json"
        var lines = (1...(CrashLog.capacity - 2)).map(crumb)
        lines += [corrupt, odd, future]
        try write((["{\"format\":\"bugeye/crash-log\",\"version\":1}"] + lines).joined(separator: "\n") + "\n", to: url)

        let log = CrashLog(fileURL: url)
        settle()
        XCTAssertNil(log.readOnlyReason, "a JSON Lines file stays writable")
        XCTAssertEqual(log.records.count, CrashLog.capacity - 1, "the unknown-kind line is not shown")
        for index in 1...3 {
            log.record(CrashEntry(kind: .breadcrumb, type: "Breadcrumb", message: "new \(index)", stackTrace: nil,
                                  threadName: nil, timestamp: Date()))
        }
        settle()

        let written = try String(contentsOf: url, encoding: .utf8).split(separator: "\n").map(String.init)
        XCTAssertEqual(written.count, 1 + CrashLog.capacity, "header and exactly the cap")
        XCTAssertTrue(written.contains(odd), "understood, unknown key: copied byte-for-byte")
        XCTAssertTrue(written.contains(future), "not understood: copied byte-for-byte")
        XCTAssertFalse(written.contains(corrupt), "corrupt: dropped by the rewrite")
        XCTAssertFalse(written.contains(crumb(1)), "the oldest unprotected lines were trimmed by position")
        XCTAssertTrue(written.contains(crumb(CrashLog.capacity - 2)))
    }

    func testLinesNotUnderstoodAreTrimmedLikeAnyUnprotectedRecord() throws {
        let url = makeTempDirectory().appendingPathComponent("crashes.jsonl")
        let future = #"{"id":"0000ff02-0000-4000-8000-00000000ff02","timestamp":1764900009002,"kind":"telepathy","type":"Future"}"#
        func fatal(_ index: Int) -> String {
            let id = String(format: "%08x-0000-4000-8000-%012x", index, index)
            return #"{"id":"\#(id)","kind":"uncaught","timestamp":\#(1_764_900_000_000 + index),"type":"Fatal"}"#
        }
        // The oldest line is the unknown one; everything else is fatal, so only it is unprotected.
        let lines = [future] + (1...(CrashLog.capacity)).map(fatal)
        try write((["{\"format\":\"bugeye/crash-log\",\"version\":1}"] + lines).joined(separator: "\n") + "\n", to: url)
        let log = CrashLog(fileURL: url)
        settle()
        log.record(CrashEntry(kind: .breadcrumb, type: "Breadcrumb", message: "x", stackTrace: nil, threadName: nil, timestamp: Date()))
        settle()
        let written = try String(contentsOf: url, encoding: .utf8)
        XCTAssertFalse(written.contains("telepathy"), "it counted toward the cap and was the oldest unprotected line")
        XCTAssertEqual(written.split(separator: "\n").count, 1 + CrashLog.capacity)
    }

    // MARK: - Coalesced writes and the critical queue

    func testAThousandWebEventsMakeAHandfulOfWrites() {
        let url = makeTempDirectory().appendingPathComponent("web-trail.json")
        let trail = WebTrail(fileURL: url)
        settle()
        let writes = countWrites(to: url) {
            let id = trail.startSession(requestedURL: URL(string: "https://a.test")!, authToken: nil)
            for index in 0..<1000 { trail.storage(.set, key: "k\(index % 7)", value: "v\(index)", for: id) }
            trail.flush()
        }
        XCTAssertLessThanOrEqual(writes, 3)
        XCTAssertGreaterThanOrEqual(writes, 1)
    }

    func testAThousandLaunchSamplesMakeAHandfulOfWrites() {
        let url = makeTempDirectory().appendingPathComponent("launch-stats.json")
        let stats = LaunchStats(fileURL: url)
        settle()
        let writes = countWrites(to: url) {
            for index in 0..<1000 { stats.add(.coldStart, durationMs: index) }
            stats.flush()
        }
        XCTAssertLessThanOrEqual(writes, 3)
        XCTAssertGreaterThanOrEqual(writes, 1)
    }

    func testTheCoalescedWriteHappensByItselfAboutASecondLater() {
        let url = makeTempDirectory().appendingPathComponent("web-trail.json")
        let trail = WebTrail(fileURL: url, writeDelay: 0.2)
        settle()
        _ = trail.startSession(requestedURL: URL(string: "https://a.test")!, authToken: nil)
        XCTAssertFalse(FileManager.default.fileExists(atPath: url.path))
        let written = NSPredicate { _, _ in FileManager.default.fileExists(atPath: url.path) }
        wait(for: [XCTNSPredicateExpectation(predicate: written, object: nil)], timeout: 30)
    }

    func testGoingToTheBackgroundWritesAtOnce() {
        let trailURL = makeTempDirectory().appendingPathComponent("web-trail.json")
        let statsURL = makeTempDirectory().appendingPathComponent("launch-stats.json")
        let trail = WebTrail(fileURL: trailURL, writeDelay: 600)
        let stats = LaunchStats(fileURL: statsURL, writeDelay: 600)
        settle()
        _ = trail.startSession(requestedURL: URL(string: "https://a.test")!, authToken: nil)
        stats.add(.coldStart, durationMs: 10)
        XCTAssertFalse(FileManager.default.fileExists(atPath: trailURL.path))

        NotificationCenter.default.post(name: UIApplication.didEnterBackgroundNotification, object: nil)
        settle()
        XCTAssertTrue(FileManager.default.fileExists(atPath: trailURL.path))
        XCTAssertTrue(FileManager.default.fileExists(atPath: statsURL.path))
    }

    func testTheCrashPathDoesNotWaitBehindABulkBacklog() throws {
        let url = makeTempDirectory().appendingPathComponent("crashes.jsonl")
        let log = CrashLog(fileURL: url)
        drainMain()
        BugeyeStorage.flushCritical()

        let unblock = blockIOQueue()
        defer { unblock() }
        let started = Date()
        log.record(CrashEntry(kind: .uncaught, type: "Boom", message: nil, stackTrace: nil, threadName: nil, timestamp: Date()),
                   synchronous: true)
        XCTAssertLessThan(Date().timeIntervalSince(started), 1, "returned while the bulk queue was stuck")
        XCTAssertTrue(try String(contentsOf: url, encoding: .utf8).contains("Boom"), "and the line is on disk")
    }

    // MARK: - Read-only notices

    func testEveryStoreSaysWhenAFileIsFromANewerBugeye() throws {
        let directory = makeTempDirectory()
        func put(_ name: String, _ text: String) throws -> URL {
            let url = directory.appendingPathComponent(name)
            try write(text, to: url)
            return url
        }
        let mocks = MockBook(fileURL: try put("mock-rules.json", #"{"format":"bugeye/mock-rules","version":2,"rules":[]}"#))
        let flags = FlagBoard(fileURL: try put("flags.json", #"{"format":"bugeye/flags","version":2,"overrides":{}}"#))
        let trail = WebTrail(fileURL: try put("web-trail.json", #"{"format":"bugeye/web-trail","version":2,"visits":[]}"#))
        let stats = LaunchStats(fileURL: try put("launch-stats.json", #"{"format":"bugeye/launch-stats","version":2,"samples":[]}"#))
        let crashes = CrashLog(fileURL: try put("crashes.jsonl", "{\"format\":\"bugeye/crash-log\",\"version\":2}\n"))
        settle()
        XCTAssertEqual(mocks.readOnlyReason, .newerVersion)
        XCTAssertEqual(flags.readOnlyReason, .newerVersion)
        XCTAssertEqual(trail.readOnlyReason, .newerVersion)
        XCTAssertEqual(stats.readOnlyReason, .newerVersion)
        XCTAssertEqual(crashes.readOnlyReason, .newerVersion)
    }

    func testTheNoticeWordingIsTheSpecs() {
        XCTAssertEqual(ReadOnlyReason.newerVersion.notice, "Saved with a newer Bugeye. Changes are not saved.")
        XCTAssertEqual(ReadOnlyReason.notUnderstood.notice, "Saved with a newer Bugeye. Changes are not saved.")
        XCTAssertEqual(ReadOnlyReason.unreadable.notice, "Could not read saved data. Changes are not saved.")
    }

    func testTheSaveFailedNoticeWording() {
        XCTAssertEqual(ReadOnlyReason.saveFailed.notice, "Changes could not be saved.")
    }

    // MARK: - A failed write says so until one succeeds

    /// Makes the directory refuse new files (a stand-in for a full or protected disk).
    private func blockWrites(in directory: URL) {
        chmod(directory.path, 0o500)
        addTeardownBlock { chmod(directory.path, 0o700) }
    }

    private func allowWrites(in directory: URL) { chmod(directory.path, 0o700) }

    func testASpecFileReportsAFailedWriteUntilTheNextOneSucceeds() throws {
        var failing = true
        let system = SpecFileSystem(writeTemp: { data, url in
            if failing { throw CocoaError(.fileWriteOutOfSpace) }
            try SpecFileSystem.live.writeTemp(data, url)
        }, replace: SpecFileSystem.live.replace)
        let file = SpecFile(url: makeTempDirectory().appendingPathComponent("flags.json"), format: "bugeye/flags", fileSystem: system)
        var changes = 0
        file.onNoticeChange = { changes += 1 }
        XCTAssertNil(file.noticeReason)
        XCTAssertFalse(file.writeDocument(FlagsDocument(overrides: [:])))
        XCTAssertEqual(file.noticeReason, .saveFailed)
        XCTAssertNil(file.readOnlyReason, "a failed save never blocks the next try")
        XCTAssertFalse(file.writeDocument(FlagsDocument(overrides: [:])))
        failing = false
        XCTAssertTrue(file.writeDocument(FlagsDocument(overrides: ["a": true])))
        XCTAssertNil(file.noticeReason)
        XCTAssertEqual(changes, 2, "told once when it failed and once when it recovered")
    }

    func testAWriteRefusedBecauseTheFileIsReadOnlyIsNotASaveFailure() throws {
        let url = makeTempDirectory().appendingPathComponent("flags.json")
        try write(#"{"format":"bugeye/flags","version":9,"overrides":{}}"#, to: url)
        let file = SpecFile(url: url, format: "bugeye/flags")
        XCTAssertFalse(file.writeDocument(FlagsDocument(overrides: [:])))
        XCTAssertEqual(file.noticeReason, .newerVersion)
        XCTAssertFalse(file.lastWriteFailed)
    }

    func testAStoreShowsChangesCouldNotBeSavedAndClearsItOnTheNextGoodWrite() throws {
        let directory = makeTempDirectory()
        let board = FlagBoard(fileURL: directory.appendingPathComponent("flags.json"))
        settle()
        XCTAssertNil(board.readOnlyReason)
        blockWrites(in: directory)
        board.set("a", enabled: true)
        settle()
        XCTAssertEqual(board.readOnlyReason, .saveFailed)
        XCTAssertTrue(board.isEnabled("a"), "the change still applies in memory")
        allowWrites(in: directory)
        board.set("b", enabled: true)
        settle()
        XCTAssertNil(board.readOnlyReason)
        let saved = try String(contentsOf: directory.appendingPathComponent("flags.json"), encoding: .utf8)
        XCTAssertTrue(saved.contains("\"a\"") && saved.contains("\"b\""))
    }

    func testTheMockBookAndTheCrashLogShowTheSameNotice() throws {
        let rulesDirectory = makeTempDirectory()
        let book = MockBook(fileURL: rulesDirectory.appendingPathComponent("mock-rules.json"))
        let crashDirectory = makeTempDirectory()
        let crashes = CrashLog(fileURL: crashDirectory.appendingPathComponent("crashes.jsonl"))
        settle()
        blockWrites(in: rulesDirectory)
        blockWrites(in: crashDirectory)
        book.upsert(newRule("x"))
        crashes.record(CrashEntry(kind: .breadcrumb, type: "Breadcrumb", message: "one", stackTrace: nil, threadName: nil, timestamp: Date()))
        settle()
        XCTAssertEqual(book.readOnlyReason, .saveFailed)
        XCTAssertEqual(crashes.readOnlyReason, .saveFailed)
        allowWrites(in: rulesDirectory)
        allowWrites(in: crashDirectory)
        book.upsert(newRule("y"))
        crashes.record(CrashEntry(kind: .breadcrumb, type: "Breadcrumb", message: "two", stackTrace: nil, threadName: nil, timestamp: Date()))
        settle()
        XCTAssertNil(book.readOnlyReason)
        XCTAssertNil(crashes.readOnlyReason)
    }

    func testAWritableStoreShowsNoNotice() {
        let board = FlagBoard(fileURL: makeTempDirectory().appendingPathComponent("flags.json"))
        settle()
        XCTAssertNil(board.readOnlyReason)
    }

    // MARK: - Flags from any thread

    func testARegisteredDefaultIsReadableFromAnyThreadAtOnce() {
        let board = FlagBoard(fileURL: makeTempDirectory().appendingPathComponent("flags.json"))
        let done = expectation(description: "read on a background thread")
        DispatchQueue.global().async {
            board.register([Flag(key: "k", title: "K", defaultValue: true)])
            XCTAssertTrue(board.isEnabled("k"), "the default does not wait for the main thread")
            done.fulfill()
        }
        wait(for: [done], timeout: 30)
    }

    func testObjectWillChangeIsAlwaysSentOnMain() {
        let board = FlagBoard(fileURL: makeTempDirectory().appendingPathComponent("flags.json"))
        settle()
        let sent = expectation(description: "change published")
        sent.assertForOverFulfill = false
        var offMain = 0
        let lock = NSLock()
        let cancellable = board.objectWillChange.sink {
            lock.lock()
            if !Thread.isMainThread { offMain += 1 }
            lock.unlock()
            sent.fulfill()
        }
        DispatchQueue.global().async { board.set("a", enabled: true) }
        wait(for: [sent], timeout: 30)
        settle()
        cancellable.cancel()
        lock.lock(); defer { lock.unlock() }
        XCTAssertEqual(offMain, 0)
    }

    // MARK: - Migration and file hygiene

    func testALegacyRuleThatCannotBeConvertedIsKept() throws {
        let defaults = makeDefaults()
        let good = #"{"id":"6A1F9F0E-0000-4000-8000-000000000001","name":"ok","pattern":"/a","isRegex":false,"enabled":true,"action":{"passthrough":{}}}"#
        let bad = #"{"name":"broken","pattern":"/b","action":{"teleport":{}}}"#
        defaults.set(Data("[\(good),\(bad)]".utf8), forKey: LegacyMigration.legacyMockRulesKey)
        let url = makeTempDirectory().appendingPathComponent("mock-rules.json")
        let book = MockBook(fileURL: url, legacyDefaults: defaults)
        settle()

        XCTAssertEqual(book.rules.map(\.name), ["ok"])
        XCTAssertNil(defaults.data(forKey: LegacyMigration.legacyMockRulesKey))
        let kept = try XCTUnwrap(defaults.data(forKey: LegacyMigration.unconvertedMockRulesKey))
        let list = try XCTUnwrap(JSONSerialization.jsonObject(with: kept) as? [[String: Any]])
        XCTAssertEqual(list.map { $0["name"] as? String }, ["broken"])
    }

    func testLoadingPrunesOldTempFilesAndKeepsTheNewestThreeUnreadableCopies() throws {
        let directory = makeTempDirectory()
        let url = directory.appendingPathComponent("x.json")
        try write(#"{"format":"bugeye/test","version":1,"items":[]}"#, to: url)
        let oldTemp = directory.appendingPathComponent(".x.json.tmp-OLD")
        let freshTemp = directory.appendingPathComponent(".x.json.tmp-FRESH")
        let other = directory.appendingPathComponent(".other.json.tmp-OLD")
        for temp in [oldTemp, freshTemp, other] { try write("t", to: temp) }
        let twoDaysAgo = Date().addingTimeInterval(-2 * 86_400)
        try FileManager.default.setAttributes([.modificationDate: twoDaysAgo], ofItemAtPath: oldTemp.path)
        try FileManager.default.setAttributes([.modificationDate: twoDaysAgo], ofItemAtPath: other.path)
        for stamp in [100, 500, 200, 400, 300] { try write("u", to: directory.appendingPathComponent("x.json.unreadable-\(stamp)")) }

        let file = SpecFile(url: url, format: "bugeye/test")
        guard case .loaded = file.readDocument(StubBody.self) else { return XCTFail() }

        let left = Set(try FileManager.default.contentsOfDirectory(atPath: directory.path))
        XCTAssertFalse(left.contains(".x.json.tmp-OLD"))
        XCTAssertTrue(left.contains(".x.json.tmp-FRESH"))
        XCTAssertTrue(left.contains(".other.json.tmp-OLD"), "another file's temp is not ours to delete")
        XCTAssertEqual(left.filter { $0.hasPrefix("x.json.unreadable-") },
                       ["x.json.unreadable-500", "x.json.unreadable-400", "x.json.unreadable-300"] as Set)
    }

    func testTheBackupExclusionIsRestoredAtEveryLoad() throws {
        let directory = makeTempDirectory()
        var values = URLResourceValues()
        values.isExcludedFromBackup = false
        var mutable = directory
        try mutable.setResourceValues(values)
        let file = SpecFile(url: directory.appendingPathComponent("x.json"), format: "bugeye/test")
        _ = file.readDocument(StubBody.self)
        XCTAssertEqual(try directory.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup, true)
    }

    func testTheUITestResetNeverRemovesAFileOnTheMainThread() throws {
        let url = makeTempDirectory().appendingPathComponent("mock-rules.json")
        try write(mockFile([rule(idA, "a")]), to: url)
        let unblock = blockIOQueue()
        let book = MockBook(fileURL: url, startsEmpty: true)
        XCTAssertTrue(FileManager.default.fileExists(atPath: url.path), "init did not touch the disk")
        unblock()
        settle()
        XCTAssertFalse(FileManager.default.fileExists(atPath: url.path))
        XCTAssertTrue(book.rules.isEmpty)
    }

    // MARK: - Matching works on a snapshot

    func testMatchingRunsOnASnapshotWhileEditsLand() {
        let book = MockBook(fileURL: makeTempDirectory().appendingPathComponent("mock-rules.json"))
        settle()
        book.upsert(newRule("stable"))
        let done = expectation(description: "matchers and editor finished")
        done.expectedFulfillmentCount = 5
        for _ in 0..<4 {
            DispatchQueue.global().async {
                for _ in 0..<2000 {
                    // The rule present before the edits started is always found, whatever lands meanwhile.
                    XCTAssertEqual(book.firstMatch(method: "GET", url: "https://a.test/stable")?.name, "stable")
                }
                done.fulfill()
            }
        }
        DispatchQueue.global().async {
            for index in 0..<200 { book.upsert(self.newRule("extra\(index)")) }
            done.fulfill()
        }
        wait(for: [done], timeout: 60)
        settle()
        XCTAssertEqual(book.rules.count, 201)
    }
}
