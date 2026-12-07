import Foundation
import Combine

final class TrafficLog: ObservableObject {
    static let shared = TrafficLog()
    static let capacity = 500
    static let byteBudget = 32 * 1024 * 1024

    // Main queue only, URLProtocol worker threads hand records over.
    @Published private(set) var transactions: [HttpExchange] = []

    private let capacity: Int
    private let byteBudget: Int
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

    /// Puts a hop just below the exchange it came before, as the list is newest first.
    func insert(_ hops: [HttpExchange], before id: UUID) {
        onMain {
            let index = self.transactions.firstIndex { $0.id == id }.map { $0 + 1 } ?? 0
            self.transactions.insert(contentsOf: hops.reversed(), at: index)
            self.heldBytes += hops.reduce(0) { $0 + Self.bodyBytes(of: $1) }
            self.evict()
        }
    }

    func update(_ transaction: HttpExchange) {
        onMain {
            if let index = self.transactions.firstIndex(where: { $0.id == transaction.id }) {
                self.heldBytes += Self.bodyBytes(of: transaction) - Self.bodyBytes(of: self.transactions[index])
                self.transactions[index] = transaction
                self.evict()
            }
        }
    }

    /// A later leg of the same call has started, so this exchange was a redirect hop.
    func markRedirectHop(_ id: UUID) {
        onMain {
            if let index = self.transactions.firstIndex(where: { $0.id == id }) {
                self.transactions[index].isRedirectHop = true
            }
        }
    }

    func clear() {
        onMain {
            self.transactions.removeAll()
            self.heldBytes = 0
        }
    }

    private func evict() {
        while transactions.count > 1 && (transactions.count > capacity || heldBytes > byteBudget) {
            heldBytes -= Self.bodyBytes(of: transactions.removeLast())
        }
    }

    static func bodyBytes(of transaction: HttpExchange) -> Int {
        transaction.requestBody.heldBytes + transaction.responseBody.heldBytes
    }

    private func onMain(_ work: @escaping () -> Void) {
        if Thread.isMainThread {
            work()
        } else {
            DispatchQueue.main.async(execute: work)
        }
    }
}
