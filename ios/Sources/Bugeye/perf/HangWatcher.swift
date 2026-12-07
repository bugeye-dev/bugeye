import Foundation
import UIKit

final class HangWatcher {
    static let shared = HangWatcher(store: .shared)

    static let defaultThreshold: TimeInterval = 0.25

    private let store: CrashLog
    private let threshold: TimeInterval
    private let debuggerAttached: () -> Bool
    private let toolsShown: (Date) -> Bool
    private let lock = NSLock()
    /// Guarded by `lock`.
    private var running = false
    private var appIsActive = true
    private var thread: Thread?
    private var observers: [NSObjectProtocol] = []

    /// Test hook, called on the watchdog thread while main is still stuck.
    var onFreezeCaptured: (([StackFrame]) -> Void)? {
        get { locked { freezeHook } }
        set { locked { freezeHook = newValue } }
    }
    private var freezeHook: (([StackFrame]) -> Void)?

    init(
        store: CrashLog, threshold: TimeInterval = HangWatcher.defaultThreshold,
        debuggerAttached: @escaping () -> Bool = MachStats.isDebuggerAttached,
        toolsShown: @escaping (Date) -> Bool = { ToolsOnScreen.shared.wereShown(since: $0) }
    ) {
        self.store = store
        self.threshold = threshold
        self.debuggerAttached = debuggerAttached
        self.toolsShown = toolsShown
    }

    func start() {
        let shouldStart: Bool = locked {
            guard !running else { return false }
            running = true
            return true
        }
        guard shouldStart else { return }
        observeAppState()
        let watchdog = Thread { [weak self] in self?.watch() }
        watchdog.name = "dev.bugeye.hang-watchdog"
        watchdog.qualityOfService = .userInteractive
        locked { thread = watchdog }
        watchdog.start()
    }

    func stop() {
        locked { running = false }
        observers.forEach(NotificationCenter.default.removeObserver)
        observers.removeAll()
    }

    private func watch() {
        // Keeps the main thread's id from being computed lazily mid-freeze.
        _ = MachStats.mainThreadId
        while locked({ running }) {
            guard locked({ appIsActive }) else {
                Thread.sleep(forTimeInterval: threshold)
                continue
            }
            let ping = Ping()
            let sentAt = Date()
            DispatchQueue.main.async { ping.answer() }
            Thread.sleep(forTimeInterval: threshold)
            guard !ping.isAnswered else { continue }

            var paused = debuggerAttached()
            let stack = MachStats.mainThreadBacktrace()
            let threads = MachStats.threads()
            let footprint = MachStats.memoryFootprint()
            onFreezeCaptured?(stack)
            while !ping.isAnswered, locked({ running }) {
                Thread.sleep(forTimeInterval: 0.05)
            }
            // A breakpoint pause is not a freeze.
            paused = paused || debuggerAttached()
            if paused { continue }
            let duration = (ping.answeredAt ?? Date()).timeIntervalSince(sentAt)
            guard duration >= threshold else { continue }
            if toolsShown(sentAt) || Self.isBugeyesOwn(stack) { continue }
            let context = FreezeContext(
                mainCPU: threads.first(where: \.isMain)?.cpuPercent, footprint: footprint)
            store.record(Self.record(duration: duration, startedAt: sentAt, stack: stack, context: context))
        }
    }

    /// A freeze inside Bugeye's own code is not the app's.
    static func isBugeyesOwn(_ stack: [StackFrame]) -> Bool {
        guard let culprit = stack.first(where: \.isInformativeAppFrame), let symbol = culprit.symbol else {
            return false
        }
        return culprit.image == "Bugeye" || FrameName.module(of: symbol) == "Bugeye"
    }

    struct FreezeContext {
        var mainCPU: Double?
        var footprint: UInt64?
    }

    static func record(
        duration: TimeInterval, startedAt: Date, stack: [StackFrame],
        context: FreezeContext
    ) -> CrashEntry {
        let mainCPU = context.mainCPU
        let footprint = context.footprint
        let culprit = stack.first(where: \.isInformativeAppFrame)
        let milliseconds = Int((duration * 1000).rounded())
        var details: [String: String] = [
            "duration-ms": "\(milliseconds)",
            "top-app-frame": culprit?.symbol ?? "none — the main thread was in system code"
        ]
        if let mainCPU {
            details["main-thread-cpu"] = String(
                format: "%.0f%% (%@)", mainCPU, mainCPU > 50 ? "busy computing" : "waiting/blocked")
        }
        if let footprint { details["memory-mb"] = String(format: "%.0f", Double(footprint) / 1_048_576) }
        return CrashEntry(
            kind: .hang,
            type: culprit?.readableName.map { "Freeze in \($0)" } ?? "Freeze (main thread in system code)",
            message: "Main thread unresponsive for \(milliseconds) ms",
            stackTrace: stack.isEmpty ? nil : stack.map(\.line).joined(separator: "\n"),
            threadName: "main",
            timestamp: startedAt,
            details: details
        )
    }

    private func observeAppState() {
        let center = NotificationCenter.default
        observers.append(
            center.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) {
                [weak self] _ in
                self?.locked { self?.appIsActive = true }
            })
        observers.append(
            center.addObserver(forName: UIApplication.willResignActiveNotification, object: nil, queue: .main) {
                [weak self] _ in
                self?.locked { self?.appIsActive = false }
            })
    }

    private func locked<T>(_ body: () -> T) -> T {
        lock.lock()
        defer { lock.unlock() }
        return body()
    }
}

private final class Ping {
    private let lock = NSLock()
    private var answered: Date?

    var isAnswered: Bool { answeredAt != nil }

    var answeredAt: Date? {
        lock.lock()
        defer { lock.unlock() }
        return answered
    }

    func answer() {
        lock.lock()
        answered = Date()
        lock.unlock()
    }
}
