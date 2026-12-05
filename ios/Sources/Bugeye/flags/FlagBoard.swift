import Foundation
import Combine

/// Registered flags and their per-device values, stored in UserDefaults.
final class FlagBoard: ObservableObject {
    static let shared = FlagBoard()

    @Published private(set) var flags: [Flag] = []

    private let defaults: UserDefaults
    private let prefix = "bugeye.flag."

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
    }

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

    func isEnabled(_ key: String) -> Bool {
        if defaults.object(forKey: prefix + key) != nil { return defaults.bool(forKey: prefix + key) }
        return flags.first { $0.key == key }?.defaultValue ?? false
    }

    func set(_ key: String, enabled: Bool) {
        defaults.set(enabled, forKey: prefix + key)
        objectWillChange.send()
    }

    func reset() {
        for flag in flags { defaults.removeObject(forKey: prefix + flag.key) }
        objectWillChange.send()
    }
}
