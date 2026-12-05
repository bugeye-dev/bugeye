import Foundation
import Combine

/// The `flags.json` body: persisted overrides only. Flag definitions come from code.
struct FlagsDocument: Codable, ReportsUnderstanding {
    var overrides: [String: Bool]
    /// False when the file has a key this build does not know. A non-boolean override is a bad
    /// record: skipped, and gone from the file on the next write.
    private(set) var isFullyUnderstood = true

    private enum Keys: String, CodingKey { case overrides }

    init(overrides: [String: Bool]) { self.overrides = overrides }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: Keys.self)
        let understood = !decoder.hasUnknownKey(besides: ["overrides"])
        var kept: [String: Bool] = [:]
        for (key, value) in try c.decode([String: JSONValue].self, forKey: .overrides) {
            if case .bool(let flag) = value { kept[key] = flag }
        }
        overrides = kept
        isFullyUnderstood = understood
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: Keys.self)
        try c.encode(overrides, forKey: .overrides)
    }
}

/// Registered flags and their per-device overrides, stored in `flags.json`.
final class FlagBoard: ObservableObject {
    static let shared = FlagBoard(fileURL: BugeyeStorage.fileURL("flags.json"), legacyDefaults: .standard)

    @Published private(set) var flags: [Flag] = []
    /// Why changes are not being saved, if they are not. Published on main after the load.
    @Published private(set) var readOnlyReason: ReadOnlyReason?

    private let lock = NSLock()
    private var listeners: [UUID: () -> Void] = [:]
    /// Registered defaults by key, readable from any thread (`flags` is main-actor state).
    private var defaults: [String: Bool] = [:]
    private let overrides = StoreState<[String: Bool]>([:])
    private let file: SpecFile?
    private var observer: NSObjectProtocol?

    /// Tests pass their own file and defaults. Loading starts at once, off the main thread;
    /// `legacyDefaults` is searched for pre-spec `bugeye.flag.<key>` values to migrate.
    init(fileURL: URL?, legacyDefaults: UserDefaults? = nil) {
        file = fileURL.map { SpecFile(url: $0, format: "bugeye/flags") }
        file?.onNoticeChange = { [weak self] in self?.publishNotice() }
        BugeyeStorage.ioQueue.async { [self] in load(legacyDefaults: legacyDefaults) }
        observer = BugeyeStorage.reloadWhenProtectedDataAvailable(on: BugeyeStorage.ioQueue) { [weak self] in self?.retryLoad() }
    }

    deinit { if let observer { NotificationCenter.default.removeObserver(observer) } }

    /// Waits for pending I/O. Tests only.
    func flush() { BugeyeStorage.flush() }

    /// Adds flags, replacing any already registered under the same key.
    func register(_ newFlags: [Flag]) {
        lock.lock()
        for flag in newFlags { defaults[flag.key] = flag.defaultEnabled }
        lock.unlock()
        let apply = {
            for flag in newFlags {
                if let index = self.flags.firstIndex(where: { $0.key == flag.key }) {
                    self.flags[index] = flag
                } else {
                    self.flags.append(flag)
                }
            }
        }
        if Thread.isMainThread { apply() } else { DispatchQueue.main.async(execute: apply) }
    }

    /// The persisted overrides, for exports. Waits (bounded) for the first load.
    var currentOverrides: [String: Bool] { overrides.read() }

    /// The override if there is one, else the registered default.
    ///
    /// May block briefly at launch: it waits (at most one second) for the first load of
    /// `flags.json` and for edits still queued, rather than answering from an empty store. Past
    /// that wait it answers from what is loaded. Safe from any thread.
    func isEnabled(_ key: String) -> Bool {
        if let override = overrides.read()[key] { return override }
        lock.lock()
        defer { lock.unlock() }
        return defaults[key] ?? false
    }

    func set(_ key: String, enabled: Bool) {
        update { $0[key] = enabled }
    }

    func reset() {
        lock.lock()
        let keys = Set(defaults.keys)
        lock.unlock()
        update { overrides in
            for key in keys { overrides.removeValue(forKey: key) }
        }
    }

    private func update(_ edit: @escaping (inout [String: Bool]) -> Void) {
        overrides.edit(edit) { [self] in
            notifyChanged()
            BugeyeStorage.ioQueue.async { [self] in persist() }
        }
    }

    /// Calls `listener` on the main queue after each toggle or reset.
    func addListener(_ listener: @escaping () -> Void) -> FlagsObservation {
        let id = UUID()
        lock.lock()
        listeners[id] = listener
        lock.unlock()
        return FlagsObservation { [weak self] in
            guard let self else { return }
            self.lock.lock()
            self.listeners[id] = nil
            self.lock.unlock()
        }
    }

    private func notifyChanged() {
        let work = {
            self.objectWillChange.send()
            self.lock.lock()
            let current = Array(self.listeners.values)
            self.lock.unlock()
            current.forEach { $0() }
        }
        if Thread.isMainThread { work() } else { DispatchQueue.main.async(execute: work) }
    }

    /// On the I/O queue: writes the latest overrides.
    private func persist() {
        file?.writeDocument(FlagsDocument(overrides: overrides.current))
    }

    private func load(legacyDefaults: UserDefaults?) {
        guard let file else { return overrides.finishLoad(nil, keepsEdits: false) }
        if let legacyDefaults { LegacyMigration.migrateFlags(from: legacyDefaults, to: file) }
        var loaded: [String: Bool]?
        if case .loaded(let document) = file.readDocument(FlagsDocument.self) { loaded = document.overrides }
        overrides.finishLoad(loaded, keepsEdits: file.readOnlyReason == .unreadable)
        publishLoaded()
    }

    /// Protected data became available: read again if the first read failed.
    private func retryLoad() {
        guard let file, overrides.isWaitingForRetry else { return }
        var base: [String: Bool] = [:]
        if case .loaded(let document) = file.readDocument(FlagsDocument.self) { base = document.overrides }
        guard file.readOnlyReason != .unreadable else { return }
        if overrides.finishRetry(base, keepsEdits: false) { persist() }
        publishLoaded()
    }

    /// A write failed or recovered.
    private func publishNotice() {
        let reason = file?.noticeReason
        DispatchQueue.main.async { [self] in readOnlyReason = reason }
    }

    private func publishLoaded() {
        let reason = file?.noticeReason
        DispatchQueue.main.async { [self] in
            readOnlyReason = reason
            objectWillChange.send()
        }
    }
}
