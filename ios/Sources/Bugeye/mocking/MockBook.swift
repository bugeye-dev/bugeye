import Foundation
import Combine

final class MockBook: ObservableObject {
    static let shared = MockBook()
    /// UI-test launches (`-bugeyeUITest`) keep their rules apart and start empty: the smoke
    /// test saves a rule for whatever call is first in the list, and before this those rules stayed
    /// enabled on the simulator and kept answering real API calls in normal use.
    private static let defaultsKey = BugeyeHub.isUITestRun ? "bugeye.mockRules.uitest" : "bugeye.mockRules"

    @Published private(set) var rules: [MockRule] = []

    private let lock = NSLock()
    private var snapshot: [MockRule] = []

    private init() {
        if BugeyeHub.isUITestRun {
            UserDefaults.standard.removeObject(forKey: Self.defaultsKey)
        }
        if let data = UserDefaults.standard.data(forKey: Self.defaultsKey),
           let decoded = try? JSONDecoder().decode([MockRule].self, from: data) {
            rules = decoded
        }
        refreshSnapshot()
    }

    /// Thread-safe; called by NetworkCapture off the main thread.
    func firstMatch(method: String, url: String) -> MockRule? {
        lock.lock()
        defer { lock.unlock() }
        return snapshot.first { $0.matches(method: method, url: url) }
    }

    func upsert(_ rule: MockRule) {
        if let index = rules.firstIndex(where: { $0.id == rule.id }) {
            rules[index] = rule
        } else {
            rules.append(rule)
        }
        persist()
    }

    func delete(at offsets: IndexSet) {
        for index in offsets.sorted(by: >) where rules.indices.contains(index) {
            rules.remove(at: index)
        }
        persist()
    }

    func setEnabled(_ enabled: Bool, for id: UUID) {
        guard let index = rules.firstIndex(where: { $0.id == id }) else { return }
        rules[index].enabled = enabled
        persist()
    }

    // Synchronous write: rules are small and the write must not be lost to a crash right after editing.
    private func persist() {
        refreshSnapshot()
        if let data = try? JSONEncoder().encode(rules) {
            UserDefaults.standard.set(data, forKey: Self.defaultsKey)
        }
    }

    private func refreshSnapshot() {
        lock.lock()
        snapshot = rules
        lock.unlock()
    }
}
