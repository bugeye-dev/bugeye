import Foundation
import Combine

/// Properties the host merges onto every event (user id, environment, …), set through
/// `Bugeye.setGlobalProperties`.
final class GlobalProperties: ObservableObject {
    static let shared = GlobalProperties()

    /// `nil` until the host reports properties for the first time.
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
