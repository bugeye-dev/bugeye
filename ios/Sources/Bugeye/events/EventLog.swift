import Foundation
import Combine

/// In-memory ring buffer of events reported by the host app. Session scoped, newest first.
final class EventLog: ObservableObject {
    static let shared = EventLog()
    static let capacity = 500

    /// Events can be logged from any thread and are funnelled onto main here.
    @Published private(set) var records: [EventEntry] = []

    init() {}

    func insert(_ entry: EventEntry) {
        onMain {
            self.records.insert(entry, at: 0)
            if self.records.count > Self.capacity {
                self.records.removeLast(self.records.count - Self.capacity)
            }
        }
    }

    func clear() {
        onMain { self.records.removeAll() }
    }

    private func onMain(_ work: @escaping () -> Void) {
        if Thread.isMainThread {
            work()
        } else {
            DispatchQueue.main.async(execute: work)
        }
    }
}
