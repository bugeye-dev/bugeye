import Foundation

/// Maps `EventEntry` to the spec `bugeye/events` document (`spec/README.md`, event).
struct EventsExporter {
    var masked = true

    func data(events: [EventEntry]) throws -> Data {
        try JSONSerialization.data(withJSONObject: document(events: events),
                                   options: [.prettyPrinted, .sortedKeys, .withoutEscapingSlashes])
    }

    /// `{format, version, events}`, oldest first.
    func document(events: [EventEntry]) -> [String: Any] {
        ["format": "bugeye/events", "version": SpecFile.supportedVersion,
         "events": events.enumerated().sorted { ($0.element.timestamp, $0.offset) < ($1.element.timestamp, $1.offset) }
            .map { record(for: $0.element) }]
    }

    /// One event as `events.json` holds it. Also what "Copy JSON" copies, so both outputs share this code.
    func record(for entry: EventEntry) -> [String: Any] {
        var record: [String: Any] = [
            "id": SpecJSON.string(entry.id),
            "timestamp": SpecJSON.milliseconds(entry.timestamp),
            "name": entry.name,
            "properties": properties(entry.properties),
            "source": entry.source
        ]
        if let category = entry.category { record["category"] = category }
        if !entry.meta.isEmpty { record["meta"] = properties(entry.meta) }
        if !entry.deliveries.isEmpty { record["deliveries"] = entry.deliveries.map(delivery(for:)) }
        return record
    }

    /// The record as pretty-printed JSON text, for the clipboard.
    func json(for entry: EventEntry) -> String { Self.text(record(for: entry), fallback: entry.name) }

    /// A property map as JSON text, masked like event properties.
    func json(properties: [String: EventValue]) -> String {
        Self.text(self.properties(properties), fallback: "{}")
    }

    private static func text(_ object: [String: Any], fallback: String) -> String {
        guard let data = try? JSONSerialization.data(withJSONObject: object,
                                                     options: [.prettyPrinted, .sortedKeys, .withoutEscapingSlashes]) else {
            return fallback
        }
        return String(data: data, encoding: .utf8) ?? fallback
    }

    private func delivery(for delivery: EventDelivery) -> [String: Any] {
        var result: [String: Any] = ["destination": delivery.destination, "status": delivery.status.rawValue]
        if let sentName = delivery.sentName { result["sentName"] = sentName }
        if let sent = delivery.sentProperties { result["sentProperties"] = properties(sent) }
        if !delivery.notes.isEmpty { result["notes"] = delivery.notes }
        if !delivery.droppedKeys.isEmpty { result["droppedKeys"] = delivery.droppedKeys }
        return result
    }

    private func properties(_ map: [String: EventValue]) -> [String: Any] {
        EventValue.foundation(masked ? EventValue.masked(map) : map)
    }
}
