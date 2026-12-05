import Foundation
import UIKit

final class HangWatcher {
    static let shared = HangWatcher(store: .shared)

    /// Apple's hang threshold.
    static let defaultThreshold: TimeInterval = 0.25

    private let store: CrashLog
    private let threshold: TimeInterval
    private let lock = NSLock()
    /// Guarded by `lock`.
    private var running = false
    private var appIsActive = true
    private var thread: Thread?
    private var observers: [NSObjectProtocol] = []

    /// Called on the watchdog thread once it has captured the stack of a freeze, while the main
    /// thread is still stuck. Lets a test hold the freeze until the watchdog has really seen it.
    var onFreezeCaptured: (() -> Void)? {
        get { locked { freezeHook } }
        set { locked { freezeHook = newValue } }
    }
    private var freezeHook: (() -> Void)?

    init(store: CrashLog, threshold: TimeInterval = HangWatcher.defaultThreshold) {
        self.store = store
        self.threshold = threshold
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

    // MARK: - Watchdog

    private func watch() {
        // Prevents the main thread's id from being computed lazily mid-freeze.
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

            // Frozen. The stack now is the stack of the freeze.
            let stack = MachStats.mainThreadBacktrace()
            let threads = MachStats.threads()
            let footprint = MachStats.memoryFootprint()
            onFreezeCaptured?()
            while !ping.isAnswered, locked({ running }) {
                Thread.sleep(forTimeInterval: 0.05)
            }
            let duration = (ping.answeredAt ?? Date()).timeIntervalSince(sentAt)
            guard duration >= threshold else { continue }
            let context = FreezeContext(mainCPU: threads.first(where: \.isMain)?.cpuPercent, footprint: footprint,
                                        debuggerAttached: MachStats.isDebuggerAttached())
            store.record(Self.record(duration: duration, startedAt: sentAt, stack: stack, context: context))
        }
    }

    /// What else was true while the main thread was stuck.
    struct FreezeContext {
        /// The main thread's CPU share at detection: busy (~100) computing, or idle (~0) waiting.
        var mainCPU: Double?
        var footprint: UInt64?
        var debuggerAttached = false
    }

    /// The Exceptions-log entry for one freeze. The list shows `type`, so it names the culprit.
    static func record(duration: TimeInterval, startedAt: Date, stack: [StackFrame],
                       context: FreezeContext) -> CrashEntry {
        let mainCPU = context.mainCPU
        let footprint = context.footprint
        let debugger = context.debuggerAttached
        let culprit = stack.first(where: \.isInformativeAppFrame)
        let milliseconds = Int((duration * 1000).rounded())
        var details: [String: String] = [
            "duration-ms": "\(milliseconds)",
            "top-app-frame": culprit?.symbol ?? "none — the main thread was in system code",
            "debugger-attached": debugger ? "yes — a breakpoint pause also looks like a freeze" : "no"
        ]
        if let mainCPU {
            // Busy (~100) = the main thread was computing; idle (~0) = it was waiting on something.
            details["main-thread-cpu"] = String(format: "%.0f%% (%@)", mainCPU, mainCPU > 50 ? "busy computing" : "waiting/blocked")
        }
        if let footprint { details["memory-mb"] = String(format: "%.0f", Double(footprint) / 1_048_576) }
        return CrashEntry(
            kind: .hang,
            type: culprit?.symbol.map { "Freeze in \($0)" } ?? "Freeze (main thread in system code)",
            message: "Main thread unresponsive for \(milliseconds) ms",
            stackTrace: stack.isEmpty ? nil : stack.map(\.line).joined(separator: "\n"),
            threadName: "main",
            timestamp: startedAt,
            details: details
        )
    }

    private func observeAppState() {
        let center = NotificationCenter.default
        observers.append(center.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { [weak self] _ in
            self?.locked { self?.appIsActive = true }
        })
        observers.append(center.addObserver(forName: UIApplication.willResignActiveNotification, object: nil, queue: .main) { [weak self] _ in
            self?.locked { self?.appIsActive = false }
        })
    }

    private func locked<T>(_ body: () -> T) -> T {
        lock.lock()
        defer { lock.unlock() }
        return body()
    }
}

/// One round trip to the main queue.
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
