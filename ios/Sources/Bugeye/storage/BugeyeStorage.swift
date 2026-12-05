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
/// the disk themselves.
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
