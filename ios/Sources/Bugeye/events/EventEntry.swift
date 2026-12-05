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
    /// The name the destination received, when it differs from the declared one.
    public var sentName: String?
    /// The complete property set the destination received, when it differs.
    var sentProperties: [String: EventValue]?

    public init(destination: String, status: Status = .sent, notes: [String] = [], droppedKeys: [String] = [],
                sentName: String? = nil, sentProperties: [String: Any]? = nil) {
        self.destination = destination
        self.status = status
        self.notes = notes
        self.droppedKeys = droppedKeys
        self.sentName = sentName
        self.sentProperties = sentProperties.map { EventValue.properties(from: $0) }
    }
}

/// One event the host app or an analytics SDK reported through `Bugeye.logEvent`.
struct EventEntry: Identifiable {
    static let appSource = "app"

    var id = UUID()
    let name: String
    /// Free-form category shown next to the name ("screen", "commerce", …).
    let category: String?
    /// `app`, or the name of the analytics SDK that queued the event.
    let source: String
    let timestamp: Date
    let properties: [String: EventValue]
    /// SDK-specific metadata that is not an event property (`distinctId`, `uuid`, `isAutomatic`).
    let meta: [String: EventValue]
    let deliveries: [EventDelivery]

    init(id: UUID = UUID(), name: String, category: String? = nil, source: String = EventEntry.appSource,
         timestamp: Date, properties: [String: EventValue] = [:], meta: [String: EventValue] = [:],
         deliveries: [EventDelivery] = []) {
        self.id = id
        self.name = name
        self.category = category
        self.source = source
        self.timestamp = timestamp
        self.properties = properties
        self.meta = meta
        self.deliveries = deliveries
    }

    var isFromApp: Bool { source == Self.appSource }

    /// Fired by the SDK itself rather than by the host app.
    var isAutomatic: Bool { meta["isAutomatic"] == .bool(true) }

    var notDelivered: [EventDelivery] {
        deliveries.filter { $0.status == .notSent }
    }

    func matches(query: String) -> Bool {
        let needle = query.trimmingCharacters(in: .whitespaces)
        guard !needle.isEmpty else { return true }
        let haystacks = [name, category ?? "", source] + deliveries.map(\.destination)
        if haystacks.contains(where: { $0.range(of: needle, options: .caseInsensitive) != nil }) { return true }
        return EventValue.object(properties).contains(needle)
    }

    /// Copy JSON: the same record, masked the same way, as `events.json` holds.
    var json: String { EventsExporter(masked: true).json(for: self) }

    static let formatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "yyyy-MM-dd HH:mm:ss.SSS"
        return formatter
    }()
}
