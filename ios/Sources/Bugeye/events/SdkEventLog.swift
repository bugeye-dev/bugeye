import Foundation
import Combine

/// In-memory events from analytics SDKs (any source but `app`), per source, newest first, so one
/// chatty SDK cannot push another's out.
final class SdkEventLog: ObservableObject {
    static let shared = SdkEventLog()
    static let capacityPerSDK = 300

    /// Events can be logged from any thread and are funnelled onto main here.
    @Published private(set) var eventsBySdk: [String: [EventEntry]] = [:]

    /// Sources in the order they first reported.
    @Published private(set) var sdks: [String] = []

    init() {}

    func records(for sdk: String) -> [EventEntry] {
        eventsBySdk[sdk] ?? []
    }

    var totalCount: Int { eventsBySdk.values.reduce(0) { $0 + $1.count } }

    func insert(_ event: EventEntry) {
        onMain {
            var list = self.eventsBySdk[event.source] ?? []
            list.insert(event, at: 0)
            if list.count > Self.capacityPerSDK {
                list.removeLast(list.count - Self.capacityPerSDK)
            }
            self.eventsBySdk[event.source] = list
            if !self.sdks.contains(event.source) { self.sdks.append(event.source) }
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
