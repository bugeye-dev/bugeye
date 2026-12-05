import Foundation

/// Where Bugeye keeps its files, the one queue all disk I/O runs on, and its UI preferences.
enum BugeyeStorage {
    /// The one serial queue for every read and write Bugeye makes. Results are published to the main
    /// actor from here. The only synchronous callers are the crash path (the uncaught-exception
    /// handler) and `ExitWatch`'s markers, and they go through `sync(_:)`.
    static let ioQueue: DispatchQueue = {
        let queue = DispatchQueue(label: "dev.bugeye.storage", qos: .utility)
        queue.setSpecific(key: queueKey, value: ())
        return queue
    }()

    private static let queueKey = DispatchSpecificKey<Void>()

    /// True when called from `ioQueue` itself.
    static var isOnIOQueue: Bool { DispatchQueue.getSpecific(key: queueKey) != nil }

    /// Runs `work` on `ioQueue` and waits. Runs it in place when already on the queue, so a nested
    /// call cannot deadlock.
    static func sync<T>(_ work: () -> T) -> T {
        isOnIOQueue ? work() : ioQueue.sync(execute: work)
    }

    /// Waits for everything queued so far. Tests only.
    static func flush() {
        sync {}
    }

    /// Waits, for at most `timeout`, until everything queued on `ioQueue` so far has run. Returns
    /// at once on the queue itself.
    static func barrier(timeout: TimeInterval = 1) {
        guard !isOnIOQueue else { return }
        let done = DispatchSemaphore(value: 0)
        ioQueue.async { done.signal() }
        _ = done.wait(timeout: .now() + timeout)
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

    private static var applicationSupport: URL? {
        FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
    }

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
///
/// Only reads wait, and only for a bounded time.
final class StoreState<Value> {
    typealias Edit = (inout Value) -> Void

    private let lock = NSLock()
    private var value: Value
    private var isLoaded = false
    private var pending = 0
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
            lock.unlock()
            done()
            return true
        }
        pending += 1
        lock.unlock()
        BugeyeStorage.ioQueue.async { [self] in
            lock.lock()
            edit(&value)
            pending -= 1
            lock.unlock()
            done()
        }
        return false
    }

    /// Installs what the first load found, on the I/O queue. `loaded` is nil when nothing was read.
    func finishLoad(_ loaded: Value?) {
        lock.lock()
        if let loaded { value = loaded }
        isLoaded = true
        lock.unlock()
        gate.open()
    }

    private func withLock<T>(_ body: () -> T) -> T {
        lock.lock()
        defer { lock.unlock() }
        return body()
    }
}

