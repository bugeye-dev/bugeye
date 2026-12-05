import Foundation
import Combine

/// One event as an analytics SDK queued it, reported through `Bugeye.logSdkEvent`.
struct SdkEvent: Identifiable {
    struct Property {
        let key: String
        let value: String
        /// Section the property is listed under in the detail screen.
        let group: String
    }

    let id = UUID()
    let sdk: String
    let name: String
    let timestamp: Date
    let distinctId: String?
    let uuid: String?
    /// Fired by the SDK itself rather than by the host app.
    let isAutomatic: Bool
    let properties: [Property]

    func matches(query: String) -> Bool {
        let needle = query.trimmingCharacters(in: .whitespaces)
        guard !needle.isEmpty else { return true }
        if name.range(of: needle, options: .caseInsensitive) != nil { return true }
        return properties.contains {
            $0.key.range(of: needle, options: .caseInsensitive) != nil
                || $0.value.range(of: needle, options: .caseInsensitive) != nil
        }
    }

    func properties(in group: String) -> [(key: String, value: String)] {
        properties.filter { $0.group == group }.map { ($0.key, $0.value) }
    }

    /// Property groups in the order they were reported.
    var groups: [String] {
        var seen: [String] = []
        for property in properties where !seen.contains(property.group) { seen.append(property.group) }
        return seen
    }

    /// The payload as sent: name, identity and the final property map.
    var json: String {
        var object: [String: Any] = [
            "sdk": sdk,
            "event": name,
            "time": Self.formatter.string(from: timestamp),
            "properties": Dictionary(properties.map { ($0.key, $0.value) }, uniquingKeysWith: { _, last in last })
        ]
        if let distinctId { object["distinct_id"] = distinctId }
        if let uuid { object["uuid"] = uuid }
        guard let data = try? JSONSerialization.data(withJSONObject: object,
                                                     options: [.prettyPrinted, .sortedKeys, .withoutEscapingSlashes]) else {
            return name
        }
        return String(data: data, encoding: .utf8) ?? name
    }

    static let formatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "yyyy-MM-dd HH:mm:ss.SSS"
        return formatter
    }()
}

/// In-memory events per SDK, newest first, so one chatty SDK cannot push another's out.
final class SdkEventLog: ObservableObject {
    static let shared = SdkEventLog()
    static let capacityPerSDK = 300

    /// SDK name → events, newest first. SDK callbacks arrive on their own threads and are
    /// funnelled onto main here.
    @Published private(set) var eventsBySdk: [String: [SdkEvent]] = [:]

    init() {}

    /// SDK names in the order they first reported.
    @Published private(set) var sdks: [String] = []

    func records(for sdk: String) -> [SdkEvent] {
        eventsBySdk[sdk] ?? []
    }

    var totalCount: Int { eventsBySdk.values.reduce(0) { $0 + $1.count } }

    func insert(_ event: SdkEvent) {
        onMain {
            var list = self.eventsBySdk[event.sdk] ?? []
            list.insert(event, at: 0)
            if list.count > Self.capacityPerSDK {
                list.removeLast(list.count - Self.capacityPerSDK)
            }
            self.eventsBySdk[event.sdk] = list
            if !self.sdks.contains(event.sdk) { self.sdks.append(event.sdk) }
        }
    }

    func clear(_ sdk: String) {
        onMain { self.eventsBySdk[sdk] = [] }
    }

    private func onMain(_ work: @escaping () -> Void) {
        if Thread.isMainThread {
            work()
        } else {
            DispatchQueue.main.async(execute: work)
        }
    }
}
