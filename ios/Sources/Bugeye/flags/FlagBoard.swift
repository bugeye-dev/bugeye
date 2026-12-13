import Foundation
import Combine

/// Persisted overrides only. Flag definitions come from code.
struct FlagsDocument: Codable, ReportsUnderstanding {
    var overrides: [String: Bool]
    /// False when the file has an unknown key. A non-boolean override is dropped on the next write.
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

final class FlagBoard: ObservableObject {
    static let shared = FlagBoard(fileURL: BugeyeStorage.fileURL("flags.json"), legacyDefaults: .standard)

    @Published private(set) var flags: [Flag] = []
    @Published private(set) var readOnlyReason: ReadOnlyReason?

    private let lock = NSLock()
    private var listeners: [UUID: (Set<String>) -> Void] = [:]
    /// Readable from any thread, since `flags` is main-actor state.
    private var defaults: [String: Bool] = [:]
    private let overrides = StoreState<[String: Bool]>([:])
    private let file: SpecFile?
    private var observer: NSObjectProtocol?

    /// `legacyDefaults` is searched for pre-spec `bugeye.flag.<key>` values to migrate.
    init(fileURL: URL?, legacyDefaults: UserDefaults? = nil) {
        file = fileURL.map { SpecFile(url: $0, format: "bugeye/flags") }
        file?.onNoticeChange = { [weak self] in self?.publishNotice() }
        BugeyeStorage.ioQueue.async { [self] in load(legacyDefaults: legacyDefaults) }
        observer = BugeyeStorage.reloadWhenProtectedDataAvailable(on: BugeyeStorage.ioQueue) { [weak self] in
            self?.retryLoad()
        }
    }

    deinit { if let observer { NotificationCenter.default.removeObserver(observer) } }

    func flush() { BugeyeStorage.flush() }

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

    var currentOverrides: [String: Bool] { overrides.read() }

    /// May block up to a second at launch for the first load. Safe from any thread.
    func isEnabled(_ key: String) -> Bool {
        if let override = overrides.read()[key] { return override }
        lock.lock()
        defer { lock.unlock() }
        return defaults[key] ?? false
    }

    func set(_ key: String, enabled: Bool) {
        update { $0[key] = enabled }
    }

    /// Drops one saved choice, so the flag follows its default again.
    func clearOverride(_ key: String) {
        update { $0.removeValue(forKey: key) }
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

    /// `listener` runs on the main queue.
    func addListener(_ listener: @escaping (Set<String>) -> Void) -> FlagsObservation {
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
            let registered = self.defaults
            self.lock.unlock()
            let overrides = self.overrides.read()
            let enabled = Set(registered.filter { overrides[$0.key] ?? $0.value }.keys)
            current.forEach { $0(enabled) }
        }
        if Thread.isMainThread { work() } else { DispatchQueue.main.async(execute: work) }
    }

    /// On the I/O queue.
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

    /// Protected data is readable now: retry a failed read.
    private func retryLoad() {
        guard let file, overrides.isWaitingForRetry else { return }
        var base: [String: Bool] = [:]
        if case .loaded(let document) = file.readDocument(FlagsDocument.self) { base = document.overrides }
        guard file.readOnlyReason != .unreadable else { return }
        if overrides.finishRetry(base, keepsEdits: false) { persist() }
        publishLoaded()
    }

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
