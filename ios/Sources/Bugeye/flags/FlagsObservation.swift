import Foundation

/// Handle for a flags listener; it stops listening on `cancel()` or when released.
public final class FlagsObservation: @unchecked Sendable {
    private let lock = NSLock()
    private var onCancel: (() -> Void)?

    init(onCancel: @escaping () -> Void) {
        self.onCancel = onCancel
    }

    public func cancel() {
        lock.lock()
        let work = onCancel
        onCancel = nil
        lock.unlock()
        work?()
    }

    deinit { cancel() }
}
