import Foundation
import UIKit

/// Where Bugeye keeps its files, the queues all disk I/O runs on, and its UI preferences.
enum BugeyeStorage {
    /// The serial queue for bulk stores: flags, mock rules, the web trail, launch stats. Results are
    /// published to the main actor from here.
    static let ioQueue: DispatchQueue = {
        let queue = DispatchQueue(label: "dev.bugeye.storage", qos: .utility)
        queue.setSpecific(key: queueKey, value: ())
        return queue
    }()

    /// A small serial queue for the two things that must land before the process dies or is
    /// suspended: the crash log (including its synchronous path in the uncaught-exception handler)
    /// and `ExitWatch`'s markers. It never carries bulk work, so a backlog on `ioQueue` cannot delay it.
    static let criticalQueue: DispatchQueue = {
        let queue = DispatchQueue(label: "dev.bugeye.storage.critical", qos: .userInitiated)
        queue.setSpecific(key: criticalKey, value: ())
        return queue
    }()

    private static let queueKey = DispatchSpecificKey<Void>()
    private static let criticalKey = DispatchSpecificKey<Void>()

    /// True when called from `ioQueue` itself.
    static var isOnIOQueue: Bool { DispatchQueue.getSpecific(key: queueKey) != nil }

    /// True when called from `criticalQueue` itself.
    static var isOnCriticalQueue: Bool { DispatchQueue.getSpecific(key: criticalKey) != nil }

    /// Runs `work` on `ioQueue` and waits. Runs it in place when already on the queue, so a nested
    /// call cannot deadlock.
    static func sync<T>(_ work: () -> T) -> T {
        isOnIOQueue ? work() : ioQueue.sync(execute: work)
    }

    /// Runs `work` on `criticalQueue` and waits (in place when already there). For the crash path and
    /// `ExitWatch`'s lifecycle markers only.
    static func criticalSync<T>(_ work: () -> T) -> T {
        isOnCriticalQueue ? work() : criticalQueue.sync(execute: work)
    }

    /// Waits for everything queued so far on `ioQueue`. Tests only.
    static func flush() {
        sync {}
    }

    /// Waits for everything queued so far on `criticalQueue`. Tests only.
    static func flushCritical() {
        criticalSync {}
    }

    /// Waits, for at most `timeout`, until everything queued on `ioQueue` so far has run. Returns
    /// at once on the queue itself.
    static func barrier(timeout: TimeInterval = 1) {
        guard !isOnIOQueue else { return }
        let done = DispatchSemaphore(value: 0)
        ioQueue.async { done.signal() }
        _ = done.wait(timeout: .now() + timeout)
    }

    /// Calls `reload` on `queue` each time protected data becomes available (first unlock after a
    /// reboot), for a store whose file could not be read until then.
    static func reloadWhenProtectedDataAvailable(on queue: DispatchQueue, _ reload: @escaping () -> Void) -> NSObjectProtocol {
        NotificationCenter.default.addObserver(forName: UIApplication.protectedDataDidBecomeAvailableNotification,
                                               object: nil, queue: nil) { _ in queue.async(execute: reload) }
    }

    /// Runs `work` on `queue` and keeps the app alive long enough to finish it, for flushing when the
    /// app goes to the background.
    static func flushInBackground(on queue: DispatchQueue, _ work: @escaping () -> Void) {
        final class Task { var id = UIBackgroundTaskIdentifier.invalid }
        let task = Task()
        task.id = UIApplication.shared.beginBackgroundTask(withName: "dev.bugeye.flush") {
            UIApplication.shared.endBackgroundTask(task.id)
        }
        queue.async {
            work()
            UIApplication.shared.endBackgroundTask(task.id)
        }
    }

    /// `Application Support/Bugeye/`. Computing the path touches no disk.
    static var defaultDirectory: URL? {
        applicationSupport?.appendingPathComponent("Bugeye", isDirectory: true)
    }

    /// UI-test launches keep their mock rules here, apart from normal use.
    static var uiTestDirectory: URL? {
        applicationSupport?.appendingPathComponent("Bugeye-uitest", isDirectory: true)
    }

    /// Where the pre-spec builds kept their files: Application Support itself.
    static var legacyDirectory: URL? { applicationSupport }

    /// The real `Application Support` folder, whatever the host.
    static var liveApplicationSupport: URL? {
        FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
    }

    /// `Application Support`, except inside a unit-test host, where a per-process temporary folder
    /// stands in so tests that use the shared stores never touch the simulator's real files.
    private static var applicationSupport: URL? {
        BugeyeHub.isUnitTestHost ? unitTestRoot : liveApplicationSupport
    }

    private static let unitTestRoot = FileManager.default.temporaryDirectory
        .appendingPathComponent("bugeye-unit-tests-\(ProcessInfo.processInfo.processIdentifier)", isDirectory: true)

    /// A spec file name inside the default directory.
    static func fileURL(_ name: String) -> URL? {
        defaultDirectory?.appendingPathComponent(name)
    }

    /// Small UI preferences (bubble position, HUD switch). Never `UserDefaults.standard`, so the
    /// host app's own defaults stay untouched.
    static let preferences: UserDefaults = UserDefaults(suiteName: "dev.bugeye") ?? .standard
}

/// Opens once a store has finished its first load. Readers that cannot work from an empty store
/// (flag values, mock rules matched on a network thread) wait here, bounded, instead of reading
/// the disk themselves. Only reads wait: edits never do (see `StoreState`).
final class LoadGate {
    private let group = DispatchGroup()
    private let lock = NSLock()
    private var isOpen = false

    init() { group.enter() }

    func open() {
        lock.lock()
        defer { lock.unlock() }
        guard !isOpen else { return }
        isOpen = true
        group.leave()
    }

    /// Returns at once when open, or when called on the I/O queue (the load itself can never
    /// finish while that queue waits on it).
    func wait(timeout: TimeInterval = 1) {
        guard !BugeyeStorage.isOnIOQueue else { return }
        if group.wait(timeout: .now() + timeout) == .timedOut {
            NSLog("Bugeye: a store was still loading after %.1fs; answering from what is loaded.", timeout)
        }
    }
}

/// The in-memory copy of a store that is edited from any thread and persisted on `ioQueue`.
///
/// Edits can never be lost to a slow load:
/// - Before the first load has finished, an edit is queued on the I/O queue behind the load and
///   applied there, so it lands on top of what the load found.
/// - After it, an edit is applied at once (readers see it immediately) while the file write is
///   queued; the write always takes the latest value when it runs. While queued edits are still
///   pending, new edits queue behind them so order is kept.
/// - While the file could not be read (`retainsEdits`), applied edits are also remembered and
///   replayed on top of the data once a retry load succeeds.
///
/// Only reads wait, and only for a bounded time.
final class StoreState<Value> {
    typealias Edit = (inout Value) -> Void

    private let lock = NSLock()
    private var value: Value
    private var isLoaded = false
    private var pending = 0
    private var retainsEdits = false
    private var retained: [Edit] = []
    private let gate = LoadGate()

    init(_ initial: Value) { value = initial }

    /// The current value after a bounded wait for the first load and for queued edits.
    func read() -> Value {
        gate.wait()
        lock.lock()
        let waits = pending > 0
        lock.unlock()
        if waits { BugeyeStorage.barrier() }
        return withLock { value }
    }

    /// The current value, no waiting. For code already on the I/O queue.
    var current: Value { withLock { value } }

    /// Applies `edit`; `done` runs after it was applied, on the thread that applied it (the caller's
    /// when applied at once, the I/O queue's when queued) and must not block.
    /// - Returns: true when the edit was applied before this call returned.
    @discardableResult
    func edit(_ edit: @escaping Edit, done: @escaping () -> Void) -> Bool {
        lock.lock()
        if isLoaded && pending == 0 {
            edit(&value)
            if retainsEdits { retained.append(edit) }
            lock.unlock()
            done()
            return true
        }
        pending += 1
        lock.unlock()
        BugeyeStorage.ioQueue.async { [self] in
            lock.lock()
            edit(&value)
            if retainsEdits { retained.append(edit) }
            pending -= 1
            lock.unlock()
            done()
        }
        return false
    }

    /// Installs what the first load found, on the I/O queue. `loaded` is nil when nothing was read.
    /// `keepsEdits` is true when the file could not be read and a retry is coming.
    func finishLoad(_ loaded: Value?, keepsEdits: Bool) {
        lock.lock()
        if let loaded { value = loaded }
        isLoaded = true
        retainsEdits = keepsEdits
        lock.unlock()
        gate.open()
    }

    /// Installs data a retry load found, then replays every edit made since. On the I/O queue.
    /// - Returns: true when edits were replayed, so the caller should write the result.
    @discardableResult
    func finishRetry(_ loaded: Value, keepsEdits: Bool) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        value = loaded
        let replay = retained
        retained = []
        retainsEdits = keepsEdits
        for edit in replay { edit(&value) }
        return !replay.isEmpty
    }

    /// True while a retry load is waiting for readable data.
    var isWaitingForRetry: Bool { withLock { retainsEdits } }

    private func withLock<T>(_ body: () -> T) -> T {
        lock.lock()
        defer { lock.unlock() }
        return body()
    }
}

/// One pending write for any number of changes: `markDirty()` schedules `action` once, `delay`
/// later, on `queue`; changes made before it fires ride along. `runNow()` fires it at once.
final class WriteCoalescer {
    private let queue: DispatchQueue
    private let delay: TimeInterval
    private let action: () -> Void
    private let lock = NSLock()
    private var isDirty = false
    private var isScheduled = false

    init(queue: DispatchQueue, delay: TimeInterval = 1, action: @escaping () -> Void) {
        self.queue = queue
        self.delay = delay
        self.action = action
    }

    func markDirty() {
        lock.lock()
        isDirty = true
        let schedule = !isScheduled
        isScheduled = true
        lock.unlock()
        guard schedule else { return }
        queue.asyncAfter(deadline: .now() + delay) { [self] in
            lock.lock()
            isScheduled = false
            lock.unlock()
            runNow()
        }
    }

    /// Runs `action` on the calling thread if anything changed since it last ran.
    /// - Returns: true when it ran.
    @discardableResult
    func runNow() -> Bool {
        lock.lock()
        let wasDirty = isDirty
        isDirty = false
        lock.unlock()
        if wasDirty { action() }
        return wasDirty
    }

    /// Forgets changes not yet written (the data they describe was cleared).
    func cancel() {
        lock.lock()
        isDirty = false
        lock.unlock()
    }
}
