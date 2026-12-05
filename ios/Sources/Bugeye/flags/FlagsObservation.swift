import Foundation

/// Token returned by `Bugeye.addFlagsListener(_:)`. Keep it for as long as you want callbacks.
public final class FlagsObservation: @unchecked Sendable {
    private let lock = NSLock()
    private var onCancel: (() -> Void)?

    init(onCancel: @escaping () -> Void) {
        self.onCancel = onCancel
    }

    /// Stops the callbacks. Calling it again does nothing.
    public func cancel() {
        lock.lock()
        let work = onCancel
        onCancel = nil
        lock.unlock()
        work?()
    }

    deinit { cancel() }
}
