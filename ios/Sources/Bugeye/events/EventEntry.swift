import Foundation

/// How one destination handled an event.
public struct EventDelivery: Equatable, Sendable {
    public enum Status: String, Sendable {
        case sent
        case sentWithChanges
        case notSent
    }

    public var destination: String
    public var status: Status
    public var sentName: String?
    /// Everything the destination received, when it differs from the declared properties.
    var sentProperties: [String: EventValue]?
    public var droppedKeys: [String]
    public var notes: [String]

    public init(
        destination: String, status: Status = .sent, sentName: String? = nil,
        sentProperties: [String: Any]? = nil, droppedKeys: [String] = [], notes: [String] = []
    ) {
        self.destination = destination
        self.status = status
        self.sentName = sentName
        self.sentProperties = sentProperties.map { EventValue.properties(from: $0) }
        self.droppedKeys = droppedKeys
        self.notes = notes
    }
}

/// One event the host app or an analytics SDK reported through `Bugeye.logEvent`.
struct EventEntry: Identifiable {
    static let appSource = "app"

    var id = UUID()
    let name: String
    let category: String?
    /// `app`, or the name of the analytics SDK that queued the event.
    let source: String
    let timestamp: Date
    let properties: [String: EventValue]
    /// Metadata that is not an event property (`distinctId`, `uuid`, `isAutomatic`).
    let meta: [String: EventValue]
    let deliveries: [EventDelivery]

    init(
        id: UUID = UUID(), name: String, category: String? = nil, source: String = EventEntry.appSource,
        timestamp: Date, properties: [String: EventValue] = [:], meta: [String: EventValue] = [:],
        deliveries: [EventDelivery] = []
    ) {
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

    /// Copy JSON: masked the same way as the record in `events.json`.
    var json: String { EventsExporter(masked: true).json(for: self) }

    static let formatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "yyyy-MM-dd HH:mm:ss.SSS"
        return formatter
    }()
}
