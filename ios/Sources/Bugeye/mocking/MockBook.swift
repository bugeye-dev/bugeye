import Foundation
import Combine

/// The mock rules (`mock-rules.json`). `state` is the source of truth, readable from any thread;
/// `rules` is its main-actor mirror for the UI. The file is read and written on the I/O queue only.
final class MockBook: ObservableObject {
    static let shared = MockBook.makeShared()

    /// UI-test launches (`-bugeyeUITest`) keep their rules in a separate directory and start empty:
    /// the smoke test saves a rule for whatever call is first in the list, and those rules must not
    /// stay enabled on the simulator and keep answering real API calls in normal use.
    private static func makeShared() -> MockBook {
        if BugeyeHub.isUITestRun {
            let url = BugeyeStorage.uiTestDirectory?.appendingPathComponent("mock-rules.json")
            if let url { try? FileManager.default.removeItem(at: url) }
            return MockBook(fileURL: url)
        }
        return MockBook(fileURL: BugeyeStorage.fileURL("mock-rules.json"),
                        legacyDefaults: .standard)
    }

    @Published private(set) var rules: [MockRule] = []

    private let state = StoreState<[MockRule]>([])
    private let file: SpecFile?

    /// Tests pass their own file and defaults; loading starts at once, off the main thread.
    /// `legacyDefaults` is searched for the pre-spec `bugeye.mockRules` key to migrate.
    init(fileURL: URL?, legacyDefaults: UserDefaults? = nil) {
        file = fileURL.map { SpecFile(url: $0, format: "bugeye/mock-rules") }
        BugeyeStorage.ioQueue.async { [self] in load(legacyDefaults: legacyDefaults) }
    }

    /// Waits for pending I/O. Tests only.
    func flush() { BugeyeStorage.flush() }

    /// Thread-safe; called by NetworkCapture off the main thread. The first enabled rule in list
    /// order that matches wins.
    func firstMatch(method: String, url: String, headers: [HeaderPair] = []) -> MockRule? {
        state.read().first { $0.matches(method: method, url: url, headers: headers) }
    }

    func upsert(_ rule: MockRule) {
        change { list in
            if let index = list.firstIndex(where: { $0.id == rule.id }) {
                list[index] = rule
            } else {
                list.append(rule)
            }
        }
    }

    /// Adds `incoming` after the existing rules; nothing is replaced or removed. A rule whose id is
    /// already taken (by an existing rule or an earlier one in `incoming`) gets a new id.
    /// - Returns: how many rules were given a new id.
    @discardableResult
    func append(_ incoming: [MockRule]) -> Int {
        var renumbered = 0
        let appliedAtOnce = change { list in
            var taken = Set(list.map(\.id))
            for var rule in incoming {
                if taken.contains(rule.id) {
                    rule.id = UUID()
                    renumbered += 1
                }
                taken.insert(rule.id)
                list.append(rule)
            }
        }
        // Still queued behind the first load: wait for it, so the count is real.
        if !appliedAtOnce { BugeyeStorage.sync {} }
        return renumbered
    }

    func delete(at offsets: IndexSet) {
        change { list in
            for index in offsets.sorted(by: >) where list.indices.contains(index) { list.remove(at: index) }
        }
    }

    func setEnabled(_ enabled: Bool, for id: UUID) {
        change { list in
            guard let index = list.firstIndex(where: { $0.id == id }) else { return }
            list[index].enabled = enabled
        }
    }

    /// Applies `edit` to the rules and saves them. Never lost to a slow load (see `StoreState`).
    /// - Returns: true when the edit was applied before this call returned.
    @discardableResult
    private func change(_ edit: @escaping (inout [MockRule]) -> Void) -> Bool {
        state.edit(edit) { [self] in
            publish()
            BugeyeStorage.ioQueue.async { [self] in persist() }
        }
    }

    /// On the I/O queue: writes the latest rules.
    private func persist() {
        file?.writeDocument(MockRulesDocument(rules: state.current))
    }

    private func load(legacyDefaults: UserDefaults?) {
        guard let file else { return state.finishLoad(nil) }
        if let legacyDefaults { LegacyMigration.migrateMockRules(from: legacyDefaults, to: file) }
        var loaded: [MockRule]?
        if case .loaded(let document) = file.readDocument(MockRulesDocument.self) { loaded = document.rules }
        state.finishLoad(loaded)
        publish()
    }

    /// Reads the latest state when it runs, so a stale load never overwrites a newer edit.
    private func publish() {
        let update = { self.rules = self.state.current }
        if Thread.isMainThread { update() } else { DispatchQueue.main.async(execute: update) }
    }
}
