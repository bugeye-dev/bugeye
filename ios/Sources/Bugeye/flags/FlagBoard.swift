import Foundation
import Combine

/// The `flags.json` body: persisted overrides only. Flag definitions come from code.
struct FlagsDocument: Codable {
    var overrides: [String: Bool]
}

/// Registered flags and their per-device overrides, stored in `flags.json`.
final class FlagBoard: ObservableObject {
    static let shared = FlagBoard(fileURL: BugeyeStorage.fileURL("flags.json"), legacyDefaults: .standard)

    @Published private(set) var flags: [Flag] = []

    private let lock = NSLock()
    private var overrides: [String: Bool] = [:]
    private let file: SpecFile?
    private let gate = LoadGate()

    /// Tests pass their own file and defaults. Loading starts at once, off the main thread;
    /// `legacyDefaults` is searched for pre-spec `bugeye.flag.<key>` values to migrate.
    init(fileURL: URL?, legacyDefaults: UserDefaults? = nil) {
        file = fileURL.map { SpecFile(url: $0, format: "bugeye/flags") }
        BugeyeStorage.ioQueue.async { [self] in load(legacyDefaults: legacyDefaults) }
    }

    /// Waits for pending I/O. Tests only.
    func flush() { BugeyeStorage.flush() }

    /// Adds flags, replacing any already registered under the same key.
    func register(_ newFlags: [Flag]) {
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
    var currentOverrides: [String: Bool] {
        gate.wait()
        lock.lock()
        defer { lock.unlock() }
        return overrides
    }

    /// The override if there is one, else the registered default. Waits (bounded) for the first
    /// load rather than answering from an empty store.
    func isEnabled(_ key: String) -> Bool {
        gate.wait()
        lock.lock()
        let override = overrides[key]
        lock.unlock()
        if let override { return override }
        return flags.first { $0.key == key }?.defaultValue ?? false
    }

    func set(_ key: String, enabled: Bool) {
        update { $0[key] = enabled }
    }

    func reset() {
        let keys = Set(flags.map(\.key))
        update { overrides in
            for key in keys { overrides.removeValue(forKey: key) }
        }
    }

    private func update(_ edit: (inout [String: Bool]) -> Void) {
        gate.wait()
        lock.lock()
        edit(&overrides)
        let snapshot = overrides
        lock.unlock()
        objectWillChange.send()
        BugeyeStorage.ioQueue.async { [file] in
            file?.writeDocument(FlagsDocument(overrides: snapshot))
        }
    }

    private func load(legacyDefaults: UserDefaults?) {
        defer { gate.open() }
        guard let file else { return }
        if let legacyDefaults { LegacyMigration.migrateFlags(from: legacyDefaults, to: file) }
        guard case .loaded(let document) = file.readDocument(FlagsDocument.self) else { return }
        lock.lock()
        overrides = document.overrides
        lock.unlock()
        DispatchQueue.main.async { self.objectWillChange.send() }
    }
}
