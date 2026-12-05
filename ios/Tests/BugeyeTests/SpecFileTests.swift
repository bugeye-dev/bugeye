import XCTest
@testable import Bugeye

final class SpecFileTests: XCTestCase {

    private struct Body: Codable, Equatable { var items: [String] }

    override func setUp() {
        super.setUp()
        BugeyeHub.resetForTesting()
    }

    override func tearDown() {
        BugeyeHub.resetForTesting()
        super.tearDown()
    }

    private func makeFile(_ name: String = "x.json", in directory: URL? = nil, fileSystem: SpecFileSystem = .live)
        -> SpecFile
    {
        SpecFile(
            url: (directory ?? makeTempDirectory()).appendingPathComponent(name), format: "bugeye/test",
            fileSystem: fileSystem,
            clock: { Date(timeIntervalSince1970: 1_800_000_000) })
    }

    func testANewerVersionLoadsNothingAndIsNeverOverwritten() throws {
        let file = makeFile()
        let original = #"{"format":"bugeye/test","version":2,"items":["from the future"]}"#
        try Data(original.utf8).write(to: file.url)

        guard case .newerVersion = file.readDocument(Body.self) else { return XCTFail("expected newerVersion") }
        XCTAssertFalse(file.writeDocument(Body(items: ["mine"])))
        file.remove()
        XCTAssertEqual(try String(contentsOf: file.url, encoding: .utf8), original)
    }

    func testAWriterThatNeverReadStillRefusesToOverwriteANewerFile() throws {
        let file = makeFile()
        let original = #"{"format":"bugeye/test","version":7,"items":[]}"#
        try Data(original.utf8).write(to: file.url)
        XCTAssertFalse(file.writeDocument(Body(items: ["mine"])))
        XCTAssertEqual(try String(contentsOf: file.url, encoding: .utf8), original)
    }

    func testANewerJSONLinesFileIsNotAppendedToOrRewritten() throws {
        let file = makeFile("x.jsonl")
        let original = "{\"format\":\"bugeye/test\",\"version\":2}\n{\"a\":1}\n"
        try Data(original.utf8).write(to: file.url)
        guard case .newerVersion = file.readLines() else { return XCTFail("expected newerVersion") }
        XCTAssertFalse(file.append(line: Data("{}".utf8)))
        XCTAssertFalse(file.rewrite(lines: []))
        XCTAssertEqual(try String(contentsOf: file.url, encoding: .utf8), original)
    }

    func testAnOlderOrCurrentVersionReads() throws {
        let file = makeFile()
        XCTAssertTrue(file.writeDocument(Body(items: ["a"])))
        guard case .loaded(let body) = file.readDocument(Body.self) else { return XCTFail() }
        XCTAssertEqual(body, Body(items: ["a"]))
    }

    func testAnUnparseableDocumentIsRenamedWithATimestampAndTheStoreStartsEmpty() throws {
        let directory = makeTempDirectory()
        let file = makeFile(in: directory)
        try Data("{ nope".utf8).write(to: file.url)
        guard case .unreadable = file.readDocument(Body.self) else { return XCTFail() }
        XCTAssertFalse(file.exists)
        XCTAssertEqual(
            try String(
                contentsOf: directory.appendingPathComponent("x.json.unreadable-1800000000000"), encoding: .utf8),
            "{ nope")
        XCTAssertTrue(file.writeDocument(Body(items: [])), "a fresh file can be written afterwards")
    }

    func testTheWrongFormatIsUnreadable() throws {
        let directory = makeTempDirectory()
        let file = makeFile(in: directory)
        try Data(#"{"format":"bugeye/other","version":1,"items":[]}"#.utf8).write(to: file.url)
        guard case .unreadable = file.readDocument(Body.self) else { return XCTFail() }
        XCTAssertFalse(file.exists)
    }

    func testAJSONLinesFileWithoutAHeaderIsUnreadable() throws {
        let directory = makeTempDirectory()
        let file = makeFile("x.jsonl", in: directory)
        try Data("{\"a\":1}\n".utf8).write(to: file.url)
        guard case .unreadable = file.readLines() else { return XCTFail() }
        XCTAssertTrue(
            try FileManager.default.contentsOfDirectory(atPath: directory.path).contains {
                $0.hasPrefix("x.jsonl.unreadable-")
            })
    }

    func testABadJSONLineIsSkippedAndTheRestKept() throws {
        let url = makeTempDirectory().appendingPathComponent("crashes.jsonl")
        let good =
            #"{"id":"00000050-0000-4000-8000-000000000050","timestamp":1764900000080,"kind":"uncaught","type":"A"}"#
        let other =
            #"{"id":"00000051-0000-4000-8000-000000000051","timestamp":1764900000081,"kind":"breadcrumb","type":"B"}"#
        let text =
            "{\"format\":\"bugeye/crash-log\",\"version\":1}\n\(good)\nthis is not json\n{\"kind\":\"fatal\"}\n\(other)\n{\"id\":\"00000"
        try Data(text.utf8).write(to: url)
        let log = CrashLog(fileURL: url)
        settle()
        XCTAssertEqual(log.records.map(\.type), ["B", "A"], "newest first, the damaged lines gone")
    }

    func testAppendAfterATornLastLineStartsANewLine() throws {
        let file = makeFile("x.jsonl")
        XCTAssertTrue(file.append(line: Data(#"{"n":1}"#.utf8)))
        let handle = try FileHandle(forWritingTo: file.url)
        try handle.seekToEnd()
        try handle.write(contentsOf: Data(#"{"n":"#.utf8))
        try handle.close()
        XCTAssertTrue(file.append(line: Data(#"{"n":3}"#.utf8)))
        guard case .loaded(let lines) = file.readLines() else { return XCTFail() }
        XCTAssertEqual(lines.last.map { String(decoding: $0, as: UTF8.self) }, #"{"n":3}"#)
    }

    func testTheFirstAppendWritesTheHeaderFirst() throws {
        let file = makeFile("x.jsonl")
        XCTAssertTrue(file.append(line: Data(#"{"n":1}"#.utf8)))
        let lines = try String(contentsOf: file.url, encoding: .utf8).split(separator: "\n")
        XCTAssertEqual(lines.map(String.init), [#"{"format":"bugeye/test","version":1}"#, #"{"n":1}"#])
    }

    private final class Recorder {
        var temps: [URL] = []
        var replaced: [(from: URL, to: URL)] = []
    }

    func testEveryWriteGoesThroughATempFileAndARename() throws {
        let recorder = Recorder()
        let live = SpecFileSystem.live
        let recording = SpecFileSystem(
            writeTemp: { data, url in
                recorder.temps.append(url); try live.writeTemp(data, url)
            },
            replace: { from, to in
                recorder.replaced.append((from, to)); try live.replace(from, to)
            })
        let file = makeFile(fileSystem: recording)

        XCTAssertTrue(file.writeDocument(Body(items: ["a"])))
        XCTAssertTrue(file.rewrite(lines: [Data("{}".utf8)]))

        XCTAssertEqual(recorder.temps.count, 2)
        for temp in recorder.temps {
            XCTAssertNotEqual(temp, file.url, "the target is never written in place")
            XCTAssertEqual(
                temp.deletingLastPathComponent(), file.url.deletingLastPathComponent(),
                "same directory, so the rename is atomic")
        }
        XCTAssertEqual(recorder.replaced.map(\.to), [file.url, file.url])
        XCTAssertEqual(recorder.replaced.map(\.from), recorder.temps)
        let leftovers = try FileManager.default.contentsOfDirectory(atPath: file.url.deletingLastPathComponent().path)
        XCTAssertEqual(leftovers, ["x.json"], "no temp file is left behind")
    }

    func testAFailedWriteKeepsTheOldFileAndCleansUp() throws {
        let file = makeFile()
        XCTAssertTrue(file.writeDocument(Body(items: ["old"])))
        let failing = SpecFile(
            url: file.url, format: "bugeye/test",
            fileSystem: SpecFileSystem(
                writeTemp: SpecFileSystem.live.writeTemp, replace: { _, _ in throw CocoaError(.fileWriteUnknown) }))
        XCTAssertFalse(failing.writeDocument(Body(items: ["new"])))
        guard case .loaded(let body) = file.readDocument(Body.self) else { return XCTFail() }
        XCTAssertEqual(body.items, ["old"])
        XCTAssertEqual(
            try FileManager.default.contentsOfDirectory(atPath: file.url.deletingLastPathComponent().path), ["x.json"])
    }

    func testTheDirectoryIsCreatedOnDemandAndExcludedFromBackup() throws {
        let parent = makeTempDirectory()
        let directory = parent.appendingPathComponent("Bugeye", isDirectory: true)
        let file = SpecFile(url: directory.appendingPathComponent("flags.json"), format: "bugeye/flags")
        XCTAssertFalse(FileManager.default.fileExists(atPath: directory.path))
        XCTAssertTrue(file.writeDocument(FlagsDocument(overrides: [:])))
        let values = try directory.resourceValues(forKeys: [.isExcludedFromBackupKey])
        XCTAssertEqual(values.isExcludedFromBackup, true)
    }

    func testTheDefaultFilesAreTheSpecNamesUnderApplicationSupportBugeye() throws {
        let directory = try XCTUnwrap(
            BugeyeStorage.liveApplicationSupport?.appendingPathComponent("Bugeye", isDirectory: true))
        XCTAssertEqual(directory.lastPathComponent, "Bugeye")
        XCTAssertEqual(directory.deletingLastPathComponent().lastPathComponent, "Application Support")
        XCTAssertNotEqual(
            BugeyeStorage.defaultDirectory, directory, "a unit-test host never uses the simulator's real folder")
        for name in [
            "mock-rules.json", "crashes.jsonl", "web-trail.json", "launch-stats.json", "flags.json",
            "session-state.json"
        ] {
            XCTAssertEqual(BugeyeStorage.fileURL(name)?.lastPathComponent, name)
        }
    }

    func testConstructingAndUsingTheStoresNeverTouchesTheDiskOnTheMainThread() {
        let directory = makeTempDirectory()
        let lock = NSLock()
        var offMain = 0
        var onMain: [URL] = []
        SpecFile.accessObserver = { url in
            lock.lock(); defer { lock.unlock() }
            if Thread.isMainThread { onMain.append(url) } else { offMain += 1 }
        }
        defer { SpecFile.accessObserver = nil }
        XCTAssertTrue(Thread.isMainThread)

        let crashes = CrashLog(fileURL: directory.appendingPathComponent("crashes.jsonl"))
        let mocks = MockBook(
            fileURL: directory.appendingPathComponent("mock-rules.json"), legacyDefaults: makeDefaults())
        let trail = WebTrail(fileURL: directory.appendingPathComponent("web-trail.json"))
        let launches = LaunchStats(fileURL: directory.appendingPathComponent("launch-stats.json"))
        let flags = FlagBoard(fileURL: directory.appendingPathComponent("flags.json"), legacyDefaults: makeDefaults())
        settle()

        crashes.record(
            CrashEntry(
                kind: .handledError, type: "T", message: nil, stackTrace: nil, threadName: nil, timestamp: Date()))
        mocks.upsert(MockRule(name: "r", url: .init(value: "/a"), action: .passthrough))
        let visit = trail.startSession(requestedURL: URL(string: "https://a.test")!, authToken: nil)
        trail.setTitle("t", for: visit)
        launches.add(.coldStart, durationMs: 5)
        flags.set("f", enabled: true)
        _ = flags.isEnabled("f")
        _ = mocks.firstMatch(method: "GET", url: "https://a.test/a")
        settle()

        lock.lock(); defer { lock.unlock() }
        XCTAssertEqual(onMain, [], "disk access happened on the main thread")
        XCTAssertGreaterThan(offMain, 0, "the observer saw the background I/O")
    }

    func testInstallDoesNoDiskAccessOnTheMainThread() {
        let lock = NSLock()
        var onMain: [URL] = []
        SpecFile.accessObserver = { url in
            lock.lock(); defer { lock.unlock() }
            if Thread.isMainThread { onMain.append(url) }
        }
        defer { SpecFile.accessObserver = nil }
        let environment = BuildEnvironment(
            isSimulator: true, hasEmbeddedProvisioningProfile: true, receiptFileName: nil)
        XCTAssertTrue(BugeyeHub.install(environment: environment))
        settle()
        lock.lock(); defer { lock.unlock() }
        XCTAssertEqual(onMain, [])
    }
}
