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

    var id = UUID()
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

/// The AI changes list, kept in `bridge-audit.json` so a revert still works after a restart. Main thread.
final class BridgeAudit: ObservableObject {
    /// Entries that can still be undone are never dropped; at this many, writes stop until some are reverted.
    static let capacity = 1000

    private let fileURL: URL?

    init(fileURL: URL? = nil) {
        self.fileURL = fileURL
        changes = Self.load(fileURL)
    }

    /// Newest first.
    @Published private(set) var changes: [BridgeChange] = []
    var clock: () -> Date = Date.init

    var isFull: Bool { revertableCount >= Self.capacity }

    var revertableCount: Int { changes.filter { !$0.isReverted }.count }

    func record(client: String, action: String, target: String, detail: String, undo: BridgeChange.Undo) {
        changes.insert(
            BridgeChange(
                timestamp: clock(), client: client, action: action, target: target, detail: detail, undo: undo),
            at: 0)
        // Only entries already undone make room, so nothing a revert could still fix is lost.
        var spare = changes.count - Self.capacity
        if spare > 0 {
            for index in changes.indices.reversed() where spare > 0 && changes[index].isReverted {
                changes.remove(at: index)
                spare -= 1
            }
        }
        save()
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
        if undone > 0 { save() }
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

// MARK: - On disk

extension BridgeAudit {
    private func save() {
        guard let fileURL else { return }
        let entries = changes.map { $0.json.merging(["undo": Self.encode($0.undo)]) { $1 } }
        guard let data = try? JSONSerialization.data(withJSONObject: ["entries": entries], options: .sortedKeys)
        else { return }
        try? FileManager.default.createDirectory(
            at: fileURL.deletingLastPathComponent(), withIntermediateDirectories: true)
        try? data.write(to: fileURL, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }

    private static func load(_ url: URL?) -> [BridgeChange] {
        guard let url, let data = try? Data(contentsOf: url),
            let root = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
            let entries = root["entries"] as? [[String: Any]]
        else { return [] }
        return entries.compactMap { entry -> BridgeChange? in
            guard let id = (entry["id"] as? String).flatMap(UUID.init(uuidString:)),
                let stamp = entry["timestamp"] as? Int64, let client = entry["client"] as? String,
                let action = entry["action"] as? String, let target = entry["target"] as? String,
                let detail = entry["detail"] as? String, let undo = decode(entry["undo"] as? [String: Any])
            else { return nil }
            var change = BridgeChange(
                timestamp: SpecJSON.date(milliseconds: stamp), client: client, action: action, target: target,
                detail: detail, undo: undo)
            change.id = id
            change.isReverted = entry["reverted"] as? Bool ?? false
            return change
        }
    }

    private static func encode(_ undo: BridgeChange.Undo) -> [String: Any] {
        switch undo {
        case .flag(let key, let previous): return ["type": "flag", "key": key, "previous": previous as Any? ?? NSNull()]
        case .removeRule(let id): return ["type": "removeRule", "id": SpecJSON.string(id)]
        case .setEnabled(let id, let previous):
            return ["type": "ruleEnabled", "id": SpecJSON.string(id), "previous": previous]
        case .restoreRule(let rule, let index):
            let data = (try? SpecJSON.makeEncoder().encode(rule)) ?? Data()
            let json = (try? JSONSerialization.jsonObject(with: data)) ?? [:]
            return ["type": "restoreRule", "rule": json, "index": index]
        }
    }

    private static func decode(_ json: [String: Any]?) -> BridgeChange.Undo? {
        guard let json, let type = json["type"] as? String else { return nil }
        let id = (json["id"] as? String).flatMap(UUID.init(uuidString:))
        switch type {
        case "flag":
            guard let key = json["key"] as? String else { return nil }
            return .flag(key: key, previous: json["previous"] as? Bool)
        case "removeRule": return id.map { .removeRule($0) }
        case "ruleEnabled":
            guard let id, let previous = json["previous"] as? Bool else { return nil }
            return .setEnabled(id, previous)
        case "restoreRule":
            guard let rule = json["rule"], let index = json["index"] as? Int,
                let data = try? JSONSerialization.data(withJSONObject: rule),
                let decoded = try? SpecJSON.makeDecoder().decode(MockRule.self, from: data)
            else { return nil }
            return .restoreRule(decoded, index: index)
        default: return nil
        }
    }
}
