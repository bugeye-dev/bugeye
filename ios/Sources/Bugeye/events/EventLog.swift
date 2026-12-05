import Foundation
import Combine

final class EventLog: ObservableObject {
    static let shared = EventLog()
    static let capacity = 500

    /// Safe from any thread; hops to main.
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
