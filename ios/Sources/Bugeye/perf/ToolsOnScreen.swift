import Foundation

/// When Bugeye's own screens are up. Frames and freezes measured then are Bugeye's, not the app's.
final class ToolsOnScreen {
    static let shared = ToolsOnScreen()

    private let lock = NSLock()
    private var shown = false
    private var hiddenAt: Date?

    /// Called on main as the tools window appears and once it has gone.
    func set(_ shown: Bool, at date: Date = Date()) {
        lock.lock()
        defer { lock.unlock() }
        if self.shown && !shown { hiddenAt = date }
        self.shown = shown
    }

    var isShown: Bool {
        lock.lock()
        defer { lock.unlock() }
        return shown
    }

    /// Whether the tools were up at any moment since `start`.
    func wereShown(since start: Date) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return shown || (hiddenAt.map { $0 >= start } ?? false)
    }
}
