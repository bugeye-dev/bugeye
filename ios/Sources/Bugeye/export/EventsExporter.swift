import Foundation

/// Maps `EventEntry` and `SdkEvent` to the spec `bugeye/events` document (`spec/README.md`, event).
struct EventsExporter {
    var masked = true

    func data(events: [EventEntry], sdkEvents: [SdkEvent]) throws -> Data {
        try JSONSerialization.data(withJSONObject: document(events: events, sdkEvents: sdkEvents),
                                   options: [.prettyPrinted, .sortedKeys, .withoutEscapingSlashes])
    }

    /// `{format, version, events}`, oldest first.
    func document(events: [EventEntry], sdkEvents: [SdkEvent]) -> [String: Any] {
        let mapped = events.map { ($0.timestamp, record(for: $0)) } + sdkEvents.map { ($0.timestamp, record(for: $0)) }
        return ["format": "bugeye/events", "version": SpecFile.supportedVersion,
                "events": mapped.enumerated().sorted { ($0.element.0, $0.offset) < ($1.element.0, $1.offset) }
                    .map(\.element.1)]
    }

    /// One event as `events.json` holds it. Also what "Copy JSON" copies, so both outputs share this code.
    func record(for entry: EventEntry) -> [String: Any] {
        var record: [String: Any] = [
            "id": SpecJSON.string(entry.id),
            "timestamp": SpecJSON.milliseconds(entry.timestamp),
            "name": entry.name,
            "properties": properties(entry.properties.map { ($0.key, $0.value) }),
            "source": "app"
        ]
        if entry.kind != "event" { record["category"] = entry.kind }
        if !entry.deliveries.isEmpty { record["deliveries"] = entry.deliveries.map(delivery(for:)) }
        return record
    }

    /// The record as pretty-printed JSON text, for the clipboard.
    func json(for entry: EventEntry) -> String { Self.text(record(for: entry), fallback: entry.name) }

    func json(for event: SdkEvent) -> String { Self.text(record(for: event), fallback: event.name) }

    /// A flat string map as JSON text, sensitive keys masked like event properties.
    func json(properties: [String: String]) -> String {
        Self.text(self.properties(properties.map { ($0.key, $0.value) }), fallback: "{}")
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
        if !delivery.notes.isEmpty { result["notes"] = delivery.notes }
        if !delivery.droppedKeys.isEmpty { result["droppedKeys"] = delivery.droppedKeys }
        return result
    }

    func record(for event: SdkEvent) -> [String: Any] {
        var meta: [String: Any] = ["isAutomatic": event.isAutomatic]
        if let distinctId = event.distinctId { meta["distinctId"] = distinctId }
        if let uuid = event.uuid { meta["uuid"] = uuid }
        return [
            "id": SpecJSON.string(event.id),
            "timestamp": SpecJSON.milliseconds(event.timestamp),
            "name": event.name,
            "properties": properties(event.properties.map { ($0.key, $0.value) }),
            "source": event.sdk,
            "meta": meta
        ]
    }

    /// Flat `key: value`; a key reported twice keeps its last value. Sensitive keys are masked.
    private func properties(_ pairs: [(String, String)]) -> [String: Any] {
        var result: [String: Any] = [:]
        for (key, value) in pairs {
            result[key] = masked && Redactor.isSensitiveName(key) ? Redactor.mask : value
        }
        return result
    }
}
