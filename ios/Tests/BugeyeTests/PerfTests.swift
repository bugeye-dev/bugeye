import XCTest
@testable import Bugeye

private var spinSink = 0

@inline(never)
func bugeyeTestBusyMainThread(
    seconds: TimeInterval, until finished: (() -> Bool)? = nil,
    onStart: (() -> Void)? = nil
) {
    let start = Date()
    onStart?()
    var nextCheck = seconds
    while true {
        let elapsed = Date().timeIntervalSince(start)
        if elapsed >= 30 { return }
        if elapsed >= nextCheck {
            // Ask rarely, so a stack grabbed mid-spin names this function and not the caller's closure.
            if finished?() ?? true { return }
            nextCheck = elapsed + 0.01
        }
        spinSink &+= 1
    }
}

final class PerfTests: XCTestCase {

    private var fileURL: URL!

    override func setUp() {
        super.setUp()
        MachStats.recordMainThread()
        fileURL = FileManager.default.temporaryDirectory.appendingPathComponent("bugeye-perf-\(UUID().uuidString).json")
    }

    override func tearDown() {
        try? FileManager.default.removeItem(at: fileURL)
        super.tearDown()
    }

    func testMemoryAndThreadReadings() throws {
        let footprint = try XCTUnwrap(MachStats.memoryFootprint())
        XCTAssertGreaterThan(footprint, 10 * 1_048_576, "a running app uses more than 10 MB")
        let threads = MachStats.threads()
        XCTAssertEqual(threads.filter(\.isMain).count, 1)
        XCTAssertEqual(threads.first(where: \.isMain)?.name, "main")
        XCTAssertGreaterThanOrEqual(MachStats.totalCPU(threads), 0)
        XCTAssertEqual(threads.map(\.cpuPercent), threads.map(\.cpuPercent).sorted(by: >), "busiest first")
    }

    func testDemangleSwiftAndCxxSymbols() {
        XCTAssertEqual(MachStats.demangle("$sSi"), "Swift.Int")
        XCTAssertEqual(MachStats.demangle("_ZN2AG5Graph11UpdateStack6updateEv"), "AG::Graph::UpdateStack::update()")
        XCTAssertEqual(MachStats.demangle("objc_msgSend"), "objc_msgSend")
    }

    func testTheEntryPointIsNeverNamedAsTheCulprit() {
        func frame(_ symbol: String) -> StackFrame {
            StackFrame(
                index: 0, address: 1, image: "MyApp.debug.dylib", symbol: symbol,
                symbolOffset: 0, imageOffset: 1, isAppCode: true)
        }
        XCTAssertFalse(frame("static MyApp.MyApp.$main() -> ()").isInformativeAppFrame)
        XCTAssertFalse(frame("main").isInformativeAppFrame)
        XCTAssertFalse(frame("__debug_main_executable_dylib_entry_point").isInformativeAppFrame)
        XCTAssertTrue(frame("MyApp.HomeViewModel.load() -> ()").isInformativeAppFrame)
    }

    func testSamplesAreSplitIntoRunningIdleAndBlocked() {
        XCTAssertEqual(
            SamplingProfiler.classify([
                "mach_msg2_trap", "mach_msg2_internal", "__CFRunLoopServiceMachPort", "__CFRunLoopRun"
            ]), .idle)
        XCTAssertEqual(
            SamplingProfiler.classify(["semaphore_wait_trap", "_dispatch_sema4_wait", "MyApp.Loader.loadSync()"]),
            .blocked)
        XCTAssertEqual(SamplingProfiler.classify(["MyApp.Parser.parse()", "__CFRunLoopRun"]), .running)
    }

    func testSelfRankingLeavesOutWaitStates() {
        func frame(_ address: UInt, _ symbol: String) -> StackFrame {
            StackFrame(
                index: 0, address: address, image: "x", symbol: symbol, symbolOffset: 0,
                imageOffset: address, isAppCode: false)
        }
        let symbols: [UInt: StackFrame] = [
            1: frame(1, "mach_msg2_trap"), 2: frame(2, "__CFRunLoopServiceMachPort"),
            3: frame(3, "work"), 4: frame(4, "semaphore_wait_trap")
        ]
        let result = SamplingProfiler.aggregate([[1, 2], [1, 2], [3, 2], [4]], threadName: "main", duration: 1) {
            $0.compactMap { symbols[$0] }
        }
        XCTAssertEqual(result.bySelf.map(\.function), ["work"])
        XCTAssertEqual(result.idleSamples, 2)
        XCTAssertEqual(result.runningSamples, 1)
        XCTAssertEqual(result.blockedSamples, 1)
    }

    func testCapturesTheFunctionTheMainThreadIsStuckIn() {
        let captured = Box<[StackFrame]>([])
        let spinning = DispatchSemaphore(value: 0)
        let captureDone = Box(false)
        let capturer = Thread {
            spinning.wait()
            captured.value = MachStats.mainThreadBacktrace()
            captureDone.value = true
        }
        capturer.start()
        bugeyeTestBusyMainThread(seconds: 0, until: { captureDone.value }, onStart: { spinning.signal() })

        let frames = captured.value
        XCTAssertFalse(frames.isEmpty, "no stack captured")
        XCTAssertTrue(
            frames.contains { $0.symbol?.contains("bugeyeTestBusyMainThread") == true },
            "stuck function missing from:\n\(frames.map(\.line).joined(separator: "\n"))")
        XCTAssertTrue(
            frames.contains { $0.symbol?.contains("testCapturesTheFunctionTheMainThreadIsStuckIn") == true },
            "its caller should be further down the stack")
    }

    func testCapturingTheCallingThreadIsRefusedNotDeadlocked() {
        XCTAssertTrue(MachStats.backtrace(ofThreadWithId: MachStats.currentThreadId).isEmpty)
    }

    func testAResponsiveMainThreadIsNotReportedAsAFreeze() {
        let store = CrashLog(fileURL: fileURL)
        settle()
        // The threshold is far above what a loaded machine does to a healthy main thread.
        let detector = HangWatcher(store: store, threshold: 5)
        detector.start()
        defer { detector.stop() }
        RunLoop.main.run(until: Date().addingTimeInterval(0.4))
        XCTAssertTrue(store.records.isEmpty, "a responsive main thread must not be reported")
    }

    func testAFreezeIsRecordedWithItsDurationAndStack() {
        let store = CrashLog(fileURL: fileURL)
        settle()
        let detector = HangWatcher(store: store)
        detector.start()
        defer { detector.stop() }
        RunLoop.main.run(until: Date().addingTimeInterval(0.4))

        // Spin until the watchdog catches this freeze; an unrelated stall first doesn't count.
        let captured = Box(false)
        detector.onFreezeCaptured = { stack in
            let culprit = stack.first(where: \.isInformativeAppFrame)?.symbol ?? ""
            if culprit.contains("bugeyeTestBusyMainThread") { captured.value = true }
        }
        let spinStart = Date()
        bugeyeTestBusyMainThread(seconds: 0.4, until: { captured.value })
        let spun = Date().timeIntervalSince(spinStart)
        XCTAssertTrue(captured.value, "the watchdog never saw the freeze")

        let isTheSpin: (CrashEntry) -> Bool = { $0.kind == .hang && $0.type.contains("bugeyeTestBusyMainThread") }
        let recorded = expectation(
            for: NSPredicate { _, _ in store.records.contains(where: isTheSpin) },
            evaluatedWith: nil)
        wait(for: [recorded], timeout: 20)
        let freeze = store.records.first(where: isTheSpin)
        let duration = Int(freeze?.details["duration-ms"] ?? "") ?? 0
        XCTAssertGreaterThanOrEqual(duration, 250)
        XCTAssertLessThanOrEqual(Double(duration), (spun + 1) * 1000, "a freeze cannot outlast the spin")
        XCTAssertTrue(freeze?.stackTrace?.contains("bugeyeTestBusyMainThread") == true)
        XCTAssertTrue(freeze?.type.contains("bugeyeTestBusyMainThread") == true, "the list row names the culprit")
    }

    func testAFreezeWhileADebuggerIsAttachedIsNotRecorded() {
        let store = CrashLog(fileURL: fileURL)
        settle()
        let detector = HangWatcher(store: store, debuggerAttached: { true })
        detector.start()
        defer { detector.stop() }
        RunLoop.main.run(until: Date().addingTimeInterval(0.4))

        let captured = Box(false)
        detector.onFreezeCaptured = { _ in captured.value = true }
        bugeyeTestBusyMainThread(seconds: 0.4, until: { captured.value })
        XCTAssertTrue(captured.value, "the watchdog never saw the stall")
        // Let the main thread answer and the watchdog finish its decision.
        RunLoop.main.run(until: Date().addingTimeInterval(0.5))
        XCTAssertTrue(store.records.isEmpty, "a breakpoint pause must not be recorded")
    }

    func testAFreezeWhileTheToolsAreOpenIsNotRecorded() {
        let store = CrashLog(fileURL: fileURL)
        settle()
        let detector = HangWatcher(store: store, debuggerAttached: { false }, toolsShown: { _ in true })
        detector.start()
        defer { detector.stop() }
        RunLoop.main.run(until: Date().addingTimeInterval(0.4))

        let captured = Box(false)
        detector.onFreezeCaptured = { _ in captured.value = true }
        bugeyeTestBusyMainThread(seconds: 0.4, until: { captured.value })
        XCTAssertTrue(captured.value, "the watchdog never saw the stall")
        RunLoop.main.run(until: Date().addingTimeInterval(0.5))
        XCTAssertTrue(store.records.isEmpty, "Bugeye's own screens are not the app's freeze")
    }

    func testAFreezeInBugeyesOwnCodeIsNotTheApps() {
        func frame(_ symbol: String, app: Bool = true) -> StackFrame {
            StackFrame(
                index: 0, address: 0, image: "MyApp", symbol: symbol, symbolOffset: 0, imageOffset: 0, isAppCode: app)
        }
        let system = frame("mach_msg2_trap", app: false)
        XCTAssertTrue(HangWatcher.isBugeyesOwn([system, frame("Bugeye.TrafficView.body.getter : some SwiftUI.View")]))
        XCTAssertTrue(
            HangWatcher.isBugeyesOwn([
                frame(
                    "closure #1 () -> () in Bugeye.OverlayPresenter.presentWindow(from: Swift.Optional<__C.CGPoint>) -> ()"
                )
            ]))
        XCTAssertTrue(
            HangWatcher.isBugeyesOwn([
                frame(
                    "protocol witness for SwiftUI.View.body.getter : A.Body in conformance Bugeye.RootView : SwiftUI.View in Bugeye"
                )
            ]))
        XCTAssertTrue(
            HangWatcher.isBugeyesOwn([frame("(extension in Bugeye):SwiftUI.View.bugeyeChrome() -> some SwiftUI.View")]))
        XCTAssertFalse(
            HangWatcher.isBugeyesOwn([
                frame("MyApp.Home.load(config: Bugeye.BugeyeConfig) -> ()"), frame("Bugeye.Bugeye.start() -> ()")
            ]))
        XCTAssertFalse(HangWatcher.isBugeyesOwn([frame("BugeyeExample.ContentView.body.getter : some SwiftUI.View")]))
        XCTAssertFalse(HangWatcher.isBugeyesOwn([system]))
    }

    func testTheToolsCountAsShownForAFreezeThatOverlapsThem() {
        let tools = ToolsOnScreen()
        let start = Date()
        XCTAssertFalse(tools.wereShown(since: start))
        tools.set(true, at: start.addingTimeInterval(1))
        XCTAssertTrue(tools.isShown)
        tools.set(false, at: start.addingTimeInterval(2))
        XCTAssertFalse(tools.isShown)
        XCTAssertTrue(tools.wereShown(since: start))
        XCTAssertFalse(tools.wereShown(since: start.addingTimeInterval(3)))
    }

    func testFramesDrawnWhileTheToolsAreUpAreNotCounted() {
        var shown = false
        let counter = FrameCounter(toolsShown: { shown })
        var time: CFTimeInterval = 100
        func run(_ seconds: Double) {
            for _ in 0..<Int(seconds * 60) {
                time += 1.0 / 60
                counter.count(frameAt: time)
            }
        }
        XCTAssertNil(counter.lastAppFramesPerSecond, "nothing measured yet")
        run(1.1)
        XCTAssertEqual(Double(counter.framesLastSecond ?? 0), 60, accuracy: 2)
        shown = true
        run(1.1)
        XCTAssertNil(counter.framesLastSecond)
        XCTAssertEqual(
            Double(counter.lastAppFramesPerSecond ?? 0), 60, accuracy: 2, "the app's rate holds while the tools are up")
        shown = false
        run(0.5)
        XCTAssertNil(counter.framesLastSecond, "the count starts over once the tools close")
        run(0.6)
        XCTAssertEqual(Double(counter.framesLastSecond ?? 0), 60, accuracy: 2)
    }

    func testFreezeRecordWithNoAppFrameSaysSo() {
        let record = HangWatcher.record(
            duration: 0.3, startedAt: Date(), stack: [],
            context: .init(mainCPU: 2, footprint: nil))
        XCTAssertEqual(record.type, "Freeze (main thread in system code)")
        XCTAssertEqual(record.details["duration-ms"], "300")
        XCTAssertTrue(record.details["main-thread-cpu"]?.contains("waiting") == true)
    }

    func testProfilerRanksTheBusyFunctionFirst() {
        let profiler = SamplingProfiler()
        profiler.profile(threadId: MachStats.mainThreadId, name: "main", duration: 0.6)
        // The sampler thread may start late, so the spin outlasts its whole window.
        bugeyeTestBusyMainThread(seconds: 2.5)

        let done = expectation(for: NSPredicate { _, _ in profiler.result != nil }, evaluatedWith: nil)
        wait(for: [done], timeout: 20)
        let result = profiler.result
        XCTAssertGreaterThanOrEqual(result?.sampleCount ?? 0, 10)
        let busy = result?.entries.first { $0.function.contains("bugeyeTestBusyMainThread") }
        XCTAssertNotNil(busy, "busy function missing from:\n\(result?.report ?? "")")
        XCTAssertGreaterThan(
            result?.percent(busy?.totalSamples ?? 0) ?? 0, 80, "it held the main thread nearly the whole time")
    }

    func testAggregateCountsSelfOnceAndTotalOncePerSample() {
        func frame(_ address: UInt, _ symbol: String) -> StackFrame {
            StackFrame(
                index: 0, address: address, image: "MyApp", symbol: symbol,
                symbolOffset: 0, imageOffset: address, isAppCode: true)
        }
        let symbols: [UInt: StackFrame] = [1: frame(1, "leaf"), 2: frame(2, "caller"), 3: frame(3, "leaf")]
        let samples: [[UInt]] = [[1, 2], [3, 2, 2], [2]]
        let result = SamplingProfiler.aggregate(samples, threadName: "t", duration: 1) { addresses in
            addresses.compactMap { symbols[$0] }
        }
        let leaf = result.entries.first { $0.function == "leaf" }
        let caller = result.entries.first { $0.function == "caller" }
        XCTAssertEqual(leaf?.selfSamples, 2)
        XCTAssertEqual(leaf?.totalSamples, 2)
        XCTAssertEqual(caller?.selfSamples, 1)
        XCTAssertEqual(caller?.totalSamples, 3, "recursion counts once per sample")
        XCTAssertEqual(result.entries.first?.function, "caller")
    }

    private func marker(
        foreground: Bool, clean: Bool = false, debugger: Bool = false,
        available: Double? = 900, warnings: Int = 0
    ) -> ExitMarker {
        var marker = ExitMarker(
            startedAt: Date(timeIntervalSince1970: 1_700_000_000),
            lastUpdate: Date(timeIntervalSince1970: 1_700_000_300), build: "506")
        marker.inForeground = foreground
        marker.cleanExit = clean
        marker.debuggerAttached = debugger
        marker.availableMB = available
        marker.memoryWarnings = warnings
        marker.footprintMB = 640
        return marker
    }

    func testPreviousSessionVerdicts() {
        XCTAssertEqual(ExitWatch.classify(nil, records: []), .unknown)
        XCTAssertEqual(ExitWatch.classify(marker(foreground: false), records: []), .clean)
        XCTAssertEqual(ExitWatch.classify(marker(foreground: true, clean: true), records: []), .clean)
        XCTAssertEqual(ExitWatch.classify(marker(foreground: true), records: []), .killed(marker(foreground: true)))
        XCTAssertEqual(
            ExitWatch.classify(marker(foreground: true, debugger: true), records: []),
            .stoppedByDebugger(marker(foreground: true, debugger: true)))

        let exception = CrashEntry(
            kind: .uncaught, type: "NSRangeException", message: nil, stackTrace: nil,
            threadName: "main", timestamp: Date(timeIntervalSince1970: 1_700_000_100))
        XCTAssertEqual(
            ExitWatch.classify(marker(foreground: true), records: [exception]),
            .crashed(type: "NSRangeException"))
        let older = CrashEntry(
            kind: .uncaught, type: "Old", message: nil, stackTrace: nil,
            threadName: nil, timestamp: Date(timeIntervalSince1970: 1_600_000_000))
        XCTAssertEqual(
            ExitWatch.classify(marker(foreground: true), records: [older]),
            .killed(marker(foreground: true)), "an exception from an earlier session doesn't count")
    }

    func testADebuggerSeenOnceMarksTheWholeRun() {
        var run = marker(foreground: true)
        run.observe(debuggerAttached: true)
        run.observe(debuggerAttached: false)
        XCTAssertEqual(ExitWatch.classify(run, records: []), .stoppedByDebugger(run))
    }

    func testAHandledErrorDoesNotMakeThePreviousRunACrash() {
        let handled = CrashEntry(
            kind: .handledError, type: "URLError", message: nil, stackTrace: nil,
            threadName: "main", timestamp: Date(timeIntervalSince1970: 1_700_000_100))
        XCTAssertEqual(
            ExitWatch.classify(marker(foreground: true), records: [handled]),
            .killed(marker(foreground: true)), "an app-logged error is not evidence of a crash")
    }

    func testLikelyCausePointsAtMemoryOnlyWithEvidence() {
        XCTAssertTrue(ExitWatch.likelyCause(marker(foreground: true, available: 40)).hasPrefix("Out of memory"))
        XCTAssertTrue(ExitWatch.likelyCause(marker(foreground: true, warnings: 2)).hasPrefix("Possibly out of memory"))
        XCTAssertTrue(ExitWatch.likelyCause(marker(foreground: true)).hasPrefix("Not memory pressure"))
    }

    func testAKilledSessionIsLoggedOnTheNextLaunch() throws {
        let storeURL = FileManager.default.temporaryDirectory.appendingPathComponent(
            "bugeye-perf-store-\(UUID().uuidString).jsonl")
        defer { try? FileManager.default.removeItem(at: storeURL) }
        let previousRun = SpecFile(url: fileURL, format: "bugeye/session-state")
        XCTAssertTrue(previousRun.writeDocument(SessionStateDocument(marker: marker(foreground: true, available: 30))))

        let store = CrashLog(fileURL: storeURL)
        let watch = ExitWatch(fileURL: fileURL, store: store)
        watch.start()
        settle()

        let killed = try XCTUnwrap(store.records.first { $0.kind == .abnormalExit })
        XCTAssertEqual(killed.details["memory-mb-at-last-reading"], "640")
        XCTAssertTrue(killed.message?.contains("Out of memory") == true)
        guard
            case .loaded(let document) = SpecFile(url: fileURL, format: "bugeye/session-state")
                .readDocument(SessionStateDocument.self)
        else { return XCTFail("marker not rewritten") }
        let current = document.marker
        XCTAssertGreaterThan(current.startedAt, Date(timeIntervalSince1970: 1_700_000_300))
    }
}

private final class Box<T> {
    private let lock = NSLock()
    private var stored: T
    init(_ value: T) { stored = value }
    var value: T {
        get { lock.lock(); defer { lock.unlock() }; return stored }
        set { lock.lock(); stored = newValue; lock.unlock() }
    }
}
