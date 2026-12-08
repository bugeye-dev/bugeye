import Foundation

/// Running and finished actions and forms by tool id. Main thread.
///
/// A run carries on when its page closes, so a second tap can't start another; its result is kept only
/// while a page that shows it is open.
final class ToolRuns: ObservableObject {
    static let shared = ToolRuns()

    enum State: Equatable {
        case running(since: Date)
        case finished(ToolCalls.RunResult)
    }

    @Published private(set) var states: [String: State] = [:]
    private var pages: [UUID: Set<String>] = [:]

    func state(_ id: String) -> State? { states[id] }

    func isRunning(_ id: String) -> Bool {
        if case .running = states[id] { return true }
        return false
    }

    /// False, and nothing starts, while `id` is still running.
    @discardableResult
    func start(_ id: String, _ work: @escaping @Sendable () async -> ToolCalls.RunResult) -> Bool {
        guard !isRunning(id) else { return false }
        states[id] = .running(since: Date())
        Task.detached {
            let result = await work()
            await MainActor.run { self.finish(id, result) }
        }
        return true
    }

    func show(_ ids: Set<String>, on page: UUID) {
        pages[page] = ids
        dropUnshown()
    }

    /// Safe from any thread, for a page's deinit.
    func close(_ page: UUID) {
        let work = { [self] in
            pages[page] = nil
            dropUnshown()
        }
        if Thread.isMainThread { work() } else { DispatchQueue.main.async(execute: work) }
    }

    /// For snapshot tests.
    func set(_ id: String, _ state: State?) { states[id] = state }

    private func finish(_ id: String, _ result: ToolCalls.RunResult) {
        states[id] = isShown(id) ? .finished(result) : nil
    }

    private func isShown(_ id: String) -> Bool { pages.values.contains { $0.contains(id) } }

    private func dropUnshown() {
        let stale = states.filter { id, state in
            if case .finished = state { return !isShown(id) }
            return false
        }
        for id in stale.keys { states[id] = nil }
    }
}
