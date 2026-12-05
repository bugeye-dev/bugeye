import XCTest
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

    // MARK: - M2-02 release guard on the facade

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

    // MARK: - M2-03 edits outlive a slow load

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

    // MARK: - M2-04 a failed read is not "no such file"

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
