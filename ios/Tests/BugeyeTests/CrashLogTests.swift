import XCTest
@testable import Bugeye

/// The Exceptions log is the one Bugeye log that must survive a relaunch — that is the whole
/// point of it after a crash — so persistence is tested against a real file.
final class CrashLogTests: XCTestCase {

    private var fileURL: URL!

    override func setUp() {
        super.setUp()
        fileURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("bugeye-exceptions-\(UUID().uuidString).jsonl")
    }

    override func tearDown() {
        try? FileManager.default.removeItem(at: fileURL)
        super.tearDown()
    }

    private func entry(_ index: Int) -> CrashEntry {
        CrashEntry(kind: .breadcrumb, type: "Breadcrumb", message: "crumb \(index)", stackTrace: nil,
                                threadName: "main", timestamp: Date(timeIntervalSince1970: TimeInterval(1_800_000_000 + index)))
    }

    func testRecordsSurviveARelaunchNewestFirstWithTheirIds() {
        let first = CrashLog(fileURL: fileURL)
        let older = entry(1)
        let newer = entry(2)
        first.record(older)
        first.record(newer)
        settle()

        let relaunched = CrashLog(fileURL: fileURL)
        settle()
        XCTAssertEqual(relaunched.records.map(\.message), ["crumb 2", "crumb 1"])
        XCTAssertEqual(relaunched.records.map(\.id), [newer.id, older.id])
    }

    func testCapIsEnforcedOnDiskNotJustInMemory() throws {
        let store = CrashLog(fileURL: fileURL)
        for index in 1...(CrashLog.capacity + 5) {
            store.record(entry(index))
        }
        settle()
        let lines = try String(contentsOf: fileURL, encoding: .utf8).split(separator: "\n")
        XCTAssertEqual(lines.count, CrashLog.capacity + 1, "the header and one line per record")

        let relaunched = CrashLog(fileURL: fileURL)
        settle()
        XCTAssertEqual(relaunched.records.count, CrashLog.capacity)
        XCTAssertEqual(relaunched.records.first?.message, "crumb \(CrashLog.capacity + 5)")
        XCTAssertEqual(relaunched.records.last?.message, "crumb 6")
    }

    func testATornLastLineIsSkipped() throws {
        let store = CrashLog(fileURL: fileURL)
        store.record(entry(1))
        settle()
        let handle = try FileHandle(forWritingTo: fileURL)
        handle.seekToEndOfFile()
        handle.write(Data(#"{"kind":"UNCAUGHT","ty"#.utf8))   // the process died mid-write
        handle.closeFile()

        let relaunched = CrashLog(fileURL: fileURL)
        settle()
        XCTAssertEqual(relaunched.records.map(\.message), ["crumb 1"])
    }

    func testClearDeletesTheFile() {
        let store = CrashLog(fileURL: fileURL)
        store.record(entry(1))
        store.clear()
        settle()
        XCTAssertFalse(FileManager.default.fileExists(atPath: fileURL.path))
        let relaunched = CrashLog(fileURL: fileURL)
        settle()
        XCTAssertTrue(relaunched.records.isEmpty)
    }

    // MARK: - Sources

    private func transaction(status: Int?, failed: String? = nil, mockRule: String? = nil,
                             reachedNetwork: Bool = false) -> HttpExchange {
        var request = URLRequest(url: URL(string: "https://x.test/api/v1/items?page=2")!)
        request.httpMethod = "POST"
        var call = HttpExchange(request: request, requestBody: .absent)
        call.statusCode = status
        call.state = failed == nil ? .completed : .failed
        call.errorDescription = failed
        call.mockRuleName = mockRule
        call.mockReachedNetwork = reachedNetwork
        return call
    }

    func testNetworkBreadcrumbsUseThePlainWording() {
        XCTAssertEqual(CrashCapture.breadcrumbMessage(for: transaction(status: 404)),
                       "net 404: POST /api/v1/items")
        XCTAssertEqual(CrashCapture.breadcrumbMessage(for: transaction(status: nil, failed: "The request timed out.")),
                       "net err: POST /api/v1/items (The request timed out.)")
        XCTAssertNil(CrashCapture.breadcrumbMessage(for: transaction(status: 200)))
        XCTAssertNil(CrashCapture.breadcrumbMessage(for: transaction(status: nil, failed: "Cancelled")))
    }

    func testMockServedFailuresAreNotBreadcrumbsButPassThroughOnesAre() {
        XCTAssertNil(CrashCapture.breadcrumbMessage(for: transaction(status: 500, mockRule: "Force 500")))
        XCTAssertNotNil(CrashCapture.breadcrumbMessage(
            for: transaction(status: 500, mockRule: "Slow", reachedNetwork: true)))
    }

    func testMetricKitCrashBecomesACrashRecord() {
        let record = CrashCapture.record(fromMetricKit: [
            "diagnostic-type": "crash",
            "signal-name": "SIGTRAP",
            "exception-type-name": "EXC_BREAKPOINT",
            "termination-reason": "unknown",
            "crashed-thread-frames": "MyApp+0x1a ; libswiftCore.dylib+0x2b",
            "last-screen": "Home",
            "payload-window-end": 1_800_000_000.0
        ])
        XCTAssertEqual(record.kind, .crash)
        XCTAssertEqual(record.type, "EXC_BREAKPOINT / SIGTRAP")
        XCTAssertNil(record.message, "an 'unknown' termination reason is noise, not a message")
        XCTAssertEqual(record.stackTrace, "MyApp+0x1a\nlibswiftCore.dylib+0x2b")
        XCTAssertEqual(record.details["last-screen"], "Home")
        XCTAssertEqual(record.timestamp, Date(timeIntervalSince1970: 1_800_000_000))
    }

    func testMetricKitHangBecomesADiagnostic() {
        let record = CrashCapture.record(fromMetricKit: ["diagnostic-type": "hang", "hang-seconds": 3.5])
        XCTAssertEqual(record.kind, .diagnostic)
        XCTAssertEqual(record.message, "Main thread blocked for 3.5 s")
    }

    // MARK: - Eviction and handled errors

    private func fatal(_ index: Int) -> CrashEntry {
        CrashEntry(kind: .uncaught, type: "NSRangeException", message: "fatal \(index)", stackTrace: nil,
                   threadName: "main", timestamp: Date(timeIntervalSince1970: TimeInterval(1_800_000_000 + index)))
    }

    func testBreadcrumbsNeverEvictRealCrashes() {
        let store = CrashLog(fileURL: fileURL)
        for index in 1...CrashLog.fatalReserve { store.record(fatal(index)) }
        for index in 1...(CrashLog.capacity * 2) { store.record(entry(index)) }
        settle()

        XCTAssertEqual(store.records.count, CrashLog.capacity)
        XCTAssertEqual(store.records.filter(\.isFatal).count, CrashLog.fatalReserve)
        XCTAssertEqual(store.records.first?.message, "crumb \(CrashLog.capacity * 2)", "newest breadcrumbs survive too")
        let relaunched = CrashLog(fileURL: fileURL)
        settle()
        XCTAssertEqual(relaunched.records.filter(\.isFatal).count, CrashLog.fatalReserve, "and the file agrees")
    }

    func testHandledErrorsAreEvictedBeforeFatalEntriesButAfterNothingNewer() {
        let store = CrashLog(fileURL: fileURL)
        store.record(fatal(1))
        for _ in 1...CrashLog.capacity {
            store.record(CrashEntry(kind: .handledError, type: "E", message: nil, stackTrace: nil,
                                    threadName: nil, timestamp: Date()))
        }
        settle()
        XCTAssertEqual(store.records.count, CrashLog.capacity)
        XCTAssertTrue(store.records.contains { $0.kind == .uncaught })
    }

    func testOnlyFatalEntriesLeftDropsTheOldest() {
        let store = CrashLog(fileURL: fileURL)
        for index in 1...(CrashLog.capacity + 1) { store.record(fatal(index)) }
        settle()
        XCTAssertEqual(store.records.count, CrashLog.capacity)
        XCTAssertEqual(store.records.first?.message, "fatal \(CrashLog.capacity + 1)")
        XCTAssertEqual(store.records.last?.message, "fatal 2")
    }

    func testAFullCrashHistoryStillRecordsNewBreadcrumbs() {
        let store = CrashLog(fileURL: fileURL)
        for index in 1...CrashLog.capacity { store.record(fatal(index)) }
        store.record(entry(1))
        settle()
        XCTAssertEqual(store.records.count, CrashLog.capacity)
        XCTAssertEqual(store.records.first?.message, "crumb 1", "the new breadcrumb is kept")
        XCTAssertEqual(store.records.last?.message, "fatal 2", "the oldest crash made room")
    }

    func testLogErrorRecordsAHandledErrorNotACrash() {
        CrashLog.shared.clear()
        settle()
        Bugeye.logError(URLError(.timedOut), message: "handled in test")
        Bugeye.logError(type: "Custom", message: "also handled")
        settle()
        let added = CrashLog.shared.records
        XCTAssertEqual(added.count, 2)
        XCTAssertEqual(added.map(\.kind), [.handledError, .handledError])
        XCTAssertFalse(added.contains { $0.outcome.contains("crashed") })
        XCTAssertFalse(added.contains { $0.isFatal })
        CrashLog.shared.clear()
        settle()
    }

    func testErrorOutcomesMapToKinds() {
        CrashLog.shared.clear()
        settle()
        Bugeye.logError(type: "A", message: "reported")
        Bugeye.logError(type: "B", message: "suppressed", outcome: .suppressed)
        Bugeye.logError(type: "C", message: "none", outcome: .none)
        Bugeye.logError(type: "D", message: "fatal", outcome: .fatal)
        settle()
        let byType = Dictionary(uniqueKeysWithValues: CrashLog.shared.records.map { ($0.type, $0) })
        XCTAssertEqual(byType["A"]?.kind, .handledError)
        XCTAssertEqual(byType["A"]?.details, [:])
        XCTAssertEqual(byType["B"]?.kind, .handledError)
        XCTAssertEqual(byType["B"]?.details, ["outcome": "suppressed"])
        XCTAssertEqual(byType["C"]?.details, ["outcome": "none"])
        XCTAssertEqual(byType["D"]?.kind, .crash)
        XCTAssertEqual(byType["D"]?.isFatal, true)
        CrashLog.shared.clear()
        settle()
    }
}
