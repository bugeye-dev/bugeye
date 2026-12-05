import Foundation
import UIKit

enum BugeyeStorage {
    /// Bulk stores: flags, mock rules, web trail, launch stats.
    static let ioQueue: DispatchQueue = {
        let queue = DispatchQueue(label: "dev.bugeye.storage", qos: .utility)
        queue.setSpecific(key: queueKey, value: ())
        return queue
    }()

    /// Only the crash log and `ExitWatch` markers, which must land before the process dies; bulk work never goes here, so an `ioQueue` backlog can't delay it.
    static let criticalQueue: DispatchQueue = {
        let queue = DispatchQueue(label: "dev.bugeye.storage.critical", qos: .userInitiated)
        queue.setSpecific(key: criticalKey, value: ())
        return queue
    }()

    private static let queueKey = DispatchSpecificKey<Void>()
    private static let criticalKey = DispatchSpecificKey<Void>()

    static var isOnIOQueue: Bool { DispatchQueue.getSpecific(key: queueKey) != nil }

    static var isOnCriticalQueue: Bool { DispatchQueue.getSpecific(key: criticalKey) != nil }

    /// Runs in place when already on the queue, so a nested call can't deadlock.
    static func sync<T>(_ work: () -> T) -> T {
        isOnIOQueue ? work() : ioQueue.sync(execute: work)
    }

    /// Crash path and `ExitWatch` markers only.
    static func criticalSync<T>(_ work: () -> T) -> T {
        isOnCriticalQueue ? work() : criticalQueue.sync(execute: work)
    }

    static func flush() {
        sync {}
    }

    static func flushCritical() {
        criticalSync {}
    }

    static func barrier(timeout: TimeInterval = 1) {
        guard !isOnIOQueue else { return }
        let done = DispatchSemaphore(value: 0)
        ioQueue.async { done.signal() }
        _ = done.wait(timeout: .now() + timeout)
    }

    /// For stores whose file stays unreadable until the first unlock after a reboot.
    static func reloadWhenProtectedDataAvailable(on queue: DispatchQueue, _ reload: @escaping () -> Void) -> NSObjectProtocol {
        NotificationCenter.default.addObserver(forName: UIApplication.protectedDataDidBecomeAvailableNotification,
                                               object: nil, queue: nil) { _ in queue.async(execute: reload) }
    }

    /// Keeps the app alive long enough to flush when it goes to the background.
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

    static var defaultDirectory: URL? {
        applicationSupport?.appendingPathComponent("Bugeye", isDirectory: true)
    }

    static var uiTestDirectory: URL? {
        applicationSupport?.appendingPathComponent("Bugeye-uitest", isDirectory: true)
    }

    /// Pre-spec builds kept their files in Application Support itself.
    static var legacyDirectory: URL? { applicationSupport }

    static var liveApplicationSupport: URL? {
        FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
    }

    /// Unit-test hosts get a per-process temp folder, so tests never touch the simulator's real files.
    private static var applicationSupport: URL? {
        BugeyeHub.isUnitTestHost ? unitTestRoot : liveApplicationSupport
    }

    private static let unitTestRoot = FileManager.default.temporaryDirectory
        .appendingPathComponent("bugeye-unit-tests-\(ProcessInfo.processInfo.processIdentifier)", isDirectory: true)

    static func fileURL(_ name: String) -> URL? {
        defaultDirectory?.appendingPathComponent(name)
    }

    /// Never `UserDefaults.standard`, so the host app's defaults stay untouched.
    static let preferences: UserDefaults = UserDefaults(suiteName: "dev.bugeye") ?? .standard
}

/// Readers that can't work from an empty store wait here, bounded, instead of reading disk; edits never wait (see `StoreState`).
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

    /// Returns at once on the I/O queue, or the load could never finish.
    func wait(timeout: TimeInterval = 1) {
        guard !BugeyeStorage.isOnIOQueue else { return }
        if group.wait(timeout: .now() + timeout) == .timedOut {
            NSLog("Bugeye: a store was still loading after %.1fs; answering from what is loaded.", timeout)
        }
    }
}

/// Edits queue behind a slow load and apply on top of it; once loaded they apply at once while the write is queued and takes the latest value. While the file is unreadable (`retainsEdits`) edits are replayed after a retry succeeds.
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

    func read() -> Value {
        gate.wait()
        lock.lock()
        let waits = pending > 0
        lock.unlock()
        if waits { BugeyeStorage.barrier() }
        return withLock { value }
    }

    var current: Value { withLock { value } }

    /// `done` runs on the applying thread and must not block.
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

    /// `loaded` is nil when nothing was read; `keepsEdits` means a retry is coming.
    func finishLoad(_ loaded: Value?, keepsEdits: Bool) {
        lock.lock()
        if let loaded { value = loaded }
        isLoaded = true
        retainsEdits = keepsEdits
        lock.unlock()
        gate.open()
    }

    /// On the I/O queue. True when edits were replayed, so the caller should write.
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

    var isWaitingForRetry: Bool { withLock { retainsEdits } }

    private func withLock<T>(_ body: () -> T) -> T {
        lock.lock()
        defer { lock.unlock() }
        return body()
    }
}

/// Many changes, one write: `markDirty()` schedules it once and later changes ride along.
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

    @discardableResult
    func runNow() -> Bool {
        lock.lock()
        let wasDirty = isDirty
        isDirty = false
        lock.unlock()
        if wasDirty { action() }
        return wasDirty
    }

    func cancel() {
        lock.lock()
        isDirty = false
        lock.unlock()
    }
}
