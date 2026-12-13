import Foundation

/// One write an agent made, with what it takes to undo it.
struct BridgeChange: Identifiable {
    enum Undo {
        /// The override before the write; nil means the flag had none.
        case flag(key: String, previous: Bool?)
        case removeRule(UUID)
        case setEnabled(UUID, Bool)
        case restoreRule(MockRule, index: Int)
    }

    let id = UUID()
    let timestamp: Date
    let client: String
    let action: String
    let target: String
    let detail: String
    let undo: Undo
    var isReverted = false

    var json: [String: Any] {
        [
            "id": SpecJSON.string(id), "timestamp": SpecJSON.milliseconds(timestamp), "client": client,
            "action": action, "target": target, "detail": detail, "reverted": isReverted
        ]
    }
}

/// The AI changes list. Kept in memory: it clears when the app restarts. Main thread.
final class BridgeAudit: ObservableObject {
    static let capacity = 200

    /// Newest first.
    @Published private(set) var changes: [BridgeChange] = []
    var clock: () -> Date = Date.init

    var revertableCount: Int { changes.filter { !$0.isReverted }.count }

    func record(client: String, action: String, target: String, detail: String, undo: BridgeChange.Undo) {
        changes.insert(
            BridgeChange(
                timestamp: clock(), client: client, action: action, target: target, detail: detail, undo: undo),
            at: 0)
        if changes.count > Self.capacity { changes.removeLast(changes.count - Self.capacity) }
    }

    /// Undoes the changes newest first, so a rule touched twice ends up as it began.
    @discardableResult
    func revertAll(in stores: BridgeStores) -> Int {
        var undone = 0
        for index in changes.indices where !changes[index].isReverted {
            apply(changes[index].undo, in: stores)
            changes[index].isReverted = true
            undone += 1
        }
        return undone
    }

    private func apply(_ undo: BridgeChange.Undo, in stores: BridgeStores) {
        switch undo {
        case .flag(let key, let previous):
            if let previous { stores.flags.set(key, enabled: previous) } else { stores.flags.clearOverride(key) }
        case .removeRule(let id):
            stores.mocks.delete(id: id)
        case .setEnabled(let id, let enabled):
            stores.mocks.setEnabled(enabled, for: id)
        case .restoreRule(let rule, let index):
            stores.mocks.insert(rule, at: index)
        }
    }
}
