import Foundation
import Combine

final class TrafficLog: ObservableObject {
    static let shared = TrafficLog()
    static let capacity = 500

    /// Newest first. Mutated on the main queue only — records arrive from URLProtocol worker
    /// threads and are funnelled here; volume is UI-scale (≤ capacity), so main-queue writes are fine.
    @Published private(set) var transactions: [HttpExchange] = []

    private init() {}

    func insert(_ transaction: HttpExchange) {
        onMain {
            self.transactions.insert(transaction, at: 0)
            if self.transactions.count > Self.capacity {
                self.transactions.removeLast(self.transactions.count - Self.capacity)
            }
        }
    }

    /// Replaces the record with the same id (in-flight → completed/failed). If the ring buffer
    /// already evicted it, the update is dropped.
    func update(_ transaction: HttpExchange) {
        onMain {
            if let index = self.transactions.firstIndex(where: { $0.id == transaction.id }) {
                self.transactions[index] = transaction
            }
        }
    }

    func clear() {
        onMain { self.transactions.removeAll() }
    }

    private func onMain(_ work: @escaping () -> Void) {
        if Thread.isMainThread {
            work()
        } else {
            DispatchQueue.main.async(execute: work)
        }
    }
}
