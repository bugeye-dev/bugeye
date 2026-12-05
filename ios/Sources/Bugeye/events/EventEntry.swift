import Foundation

/// How one destination (analytics backend, logger, …) handled an event.
public struct EventDelivery: Equatable {
    public enum Status: String {
        case sent
        case sentWithChanges
        case notSent
    }

    public var destination: String
    public var status: Status
    public var notes: [String]
    /// Property keys the destination did not receive.
    public var droppedKeys: [String]

    public init(destination: String, status: Status = .sent, notes: [String] = [], droppedKeys: [String] = []) {
        self.destination = destination
        self.status = status
        self.notes = notes
        self.droppedKeys = droppedKeys
    }
}

/// One event the host app reported through `Bugeye.logEvent`.
struct EventEntry: Identifiable {
    let id = UUID()
    let name: String
    /// Free-form category shown next to the name ("event", "screen", …).
    let kind: String
    let timestamp: Date
    let properties: [String: EventValue]
    let deliveries: [EventDelivery]

    var notDelivered: [EventDelivery] {
        deliveries.filter { $0.status == .notSent }
    }

    func matches(query: String) -> Bool {
        let needle = query.trimmingCharacters(in: .whitespaces)
        guard !needle.isEmpty else { return true }
        let haystacks = [name, kind] + deliveries.map(\.destination)
        if haystacks.contains(where: { $0.range(of: needle, options: .caseInsensitive) != nil }) { return true }
        return EventValue.object(properties).contains(needle)
    }

    /// Copy JSON: the same record, masked the same way, as `events.json` holds.
    var json: String { EventsExporter(masked: true).json(for: self) }

    static let formatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return formatter
    }()
}
