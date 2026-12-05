import Foundation
import Combine

final class GlobalProperties: ObservableObject {
    static let shared = GlobalProperties()

    /// Nil until the host first reports properties.
    @Published private(set) var values: [String: EventValue]?

    init() {}

    func set(_ properties: [String: EventValue]) {
        if Thread.isMainThread {
            values = properties
        } else {
            DispatchQueue.main.async { self.values = properties }
        }
    }
}
