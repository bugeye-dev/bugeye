import Foundation

/// The links the Links screen shows; `Bugeye.setLinks` replaces them.
enum LinkBook {
    private static let lock = NSLock()
    private static var current: [DevLink] = []

    static var links: [DevLink] {
        get { lock.lock(); defer { lock.unlock() }; return current }
        set { lock.lock(); current = newValue; lock.unlock() }
    }
}
