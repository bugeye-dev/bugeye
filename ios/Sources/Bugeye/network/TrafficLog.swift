import Foundation
import Combine

/// The captured calls, newest first, held to a memory budget: at most `capacity` exchanges and
/// `byteBudget` bytes of captured body text in total. When either is exceeded the oldest go first.
final class TrafficLog: ObservableObject {
    static let shared = TrafficLog()
    static let capacity = 500
    static let byteBudget = 32 * 1024 * 1024

    /// Newest first. Mutated on the main queue only: records arrive from URLProtocol worker
    /// threads and are funnelled here; volume is UI-scale (<= capacity), so main-queue writes are fine.
    @Published private(set) var transactions: [HttpExchange] = []

    private let capacity: Int
    private let byteBudget: Int
    /// Body text held by `transactions`. Main queue only.
    private(set) var heldBytes = 0

    init(capacity: Int = TrafficLog.capacity, byteBudget: Int = TrafficLog.byteBudget) {
        self.capacity = capacity
        self.byteBudget = byteBudget
    }

    func insert(_ transaction: HttpExchange) {
        onMain {
            self.transactions.insert(transaction, at: 0)
            self.heldBytes += Self.bodyBytes(of: transaction)
            self.evict()
        }
    }

    /// Replaces the record with the same id (in-flight to completed/failed). If the ring buffer
    /// already evicted it, the update is dropped.
    func update(_ transaction: HttpExchange) {
        onMain {
            if let index = self.transactions.firstIndex(where: { $0.id == transaction.id }) {
                self.heldBytes += Self.bodyBytes(of: transaction) - Self.bodyBytes(of: self.transactions[index])
                self.transactions[index] = transaction
                self.evict()
            }
        }
    }

    func clear() {
        onMain {
            self.transactions.removeAll()
            self.heldBytes = 0
        }
    }

    /// Drops the oldest exchanges until both limits hold. The newest one always stays.
    private func evict() {
        while transactions.count > 1 && (transactions.count > capacity || heldBytes > byteBudget) {
            heldBytes -= Self.bodyBytes(of: transactions.removeLast())
        }
    }

    /// UTF-8 bytes of the body text this exchange keeps in memory (request and response).
    static func bodyBytes(of transaction: HttpExchange) -> Int {
        (transaction.requestBody.capturedText?.utf8.count ?? 0) + (transaction.responseBody.capturedText?.utf8.count ?? 0)
    }

    private func onMain(_ work: @escaping () -> Void) {
        if Thread.isMainThread {
            work()
        } else {
            DispatchQueue.main.async(execute: work)
        }
    }
}
