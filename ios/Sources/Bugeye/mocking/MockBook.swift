import Foundation
import Combine

// `state` is the source of truth for any thread, `rules` mirrors it on main for the UI.
final class MockBook: ObservableObject {
    static let shared = MockBook.makeShared()

    /// UI-test launches start empty in their own directory, so smoke-test rules never hit real calls.
    private static func makeShared() -> MockBook {
        if BugeyeHub.isUITestRun {
            return MockBook(
                fileURL: BugeyeStorage.uiTestDirectory?.appendingPathComponent("mock-rules.json"),
                startsEmpty: true)
        }
        return MockBook(
            fileURL: BugeyeStorage.fileURL("mock-rules.json"),
            legacyDefaults: .standard)
    }

    @Published private(set) var rules: [MockRule] = []
    @Published private(set) var readOnlyReason: ReadOnlyReason?

    private let state = StoreState<[MockRule]>([])
    private let file: SpecFile?
    private var observer: NSObjectProtocol?

    init(fileURL: URL?, legacyDefaults: UserDefaults? = nil, startsEmpty: Bool = false) {
        file = fileURL.map { SpecFile(url: $0, format: "bugeye/mock-rules") }
        file?.onNoticeChange = { [weak self] in self?.publishReadOnly() }
        BugeyeStorage.ioQueue.async { [self] in load(legacyDefaults: legacyDefaults, startsEmpty: startsEmpty) }
        observer = BugeyeStorage.reloadWhenProtectedDataAvailable(on: BugeyeStorage.ioQueue) { [weak self] in
            self?.retryLoad()
        }
    }

    deinit { if let observer { NotificationCenter.default.removeObserver(observer) } }

    func flush() { BugeyeStorage.flush() }

    /// First enabled matching rule in list order wins. Safe off the main thread.
    func firstMatch(method: String, url: String, headers: [HeaderPair] = []) -> MockRule? {
        state.read().first { $0.matches(method: method, url: url, headers: headers) }
    }

    /// Every rule in order, current even right after an edit. Safe off the main thread.
    func snapshot() -> [MockRule] { state.read() }

    func upsert(_ rule: MockRule) {
        change { list in
            if let index = list.firstIndex(where: { $0.id == rule.id }) {
                list[index] = rule
            } else {
                list.append(rule)
            }
        }
    }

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
        if !appliedAtOnce { BugeyeStorage.sync {} }
        return renumbered
    }

    func delete(at offsets: IndexSet) {
        change { list in
            for index in offsets.sorted(by: >) where list.indices.contains(index) { list.remove(at: index) }
        }
    }

    func delete(id: UUID) {
        change { $0.removeAll { $0.id == id } }
    }

    /// Puts a rule back where it was; does nothing if the id is already in the list.
    func insert(_ rule: MockRule, at index: Int) {
        change { list in
            guard !list.contains(where: { $0.id == rule.id }) else { return }
            list.insert(rule, at: min(max(0, index), list.count))
        }
    }

    func setEnabled(_ enabled: Bool, for id: UUID) {
        change { list in
            guard let index = list.firstIndex(where: { $0.id == id }) else { return }
            list[index].enabled = enabled
        }
    }

    @discardableResult
    private func change(_ edit: @escaping (inout [MockRule]) -> Void) -> Bool {
        state.edit(edit) { [self] in
            publish()
            BugeyeStorage.ioQueue.async { [self] in persist() }
        }
    }

    private func persist() {
        file?.writeDocument(MockRulesDocument(rules: state.current))
    }

    private func load(legacyDefaults: UserDefaults?, startsEmpty: Bool) {
        guard let file else { return state.finishLoad(nil, keepsEdits: false) }
        if startsEmpty { try? FileManager.default.removeItem(at: file.url) }
        if let legacyDefaults { LegacyMigration.migrateMockRules(from: legacyDefaults, to: file) }
        var loaded: [MockRule]?
        if case .loaded(let document) = file.readDocument(MockRulesDocument.self) { loaded = document.rules }
        state.finishLoad(loaded, keepsEdits: file.readOnlyReason == .unreadable)
        publish()
        publishReadOnly()
    }

    /// Retries when protected data becomes available after a failed first read.
    private func retryLoad() {
        guard let file, state.isWaitingForRetry else { return }
        var base: [MockRule] = []
        if case .loaded(let document) = file.readDocument(MockRulesDocument.self) { base = document.rules }
        guard file.readOnlyReason != .unreadable else { return }
        if state.finishRetry(base, keepsEdits: false) { persist() }
        publish()
        publishReadOnly()
    }

    private func publishReadOnly() {
        let reason = file?.noticeReason
        DispatchQueue.main.async { self.readOnlyReason = reason }
    }

    /// Reads the latest state when it runs, so a stale load never overwrites a newer edit.
    private func publish() {
        let update = { self.rules = self.state.current }
        if Thread.isMainThread { update() } else { DispatchQueue.main.async(execute: update) }
    }
}
