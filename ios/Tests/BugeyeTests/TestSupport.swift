import XCTest
@testable import Bugeye

extension XCTestCase {
    /// Waits until everything queued on Bugeye's I/O queues has run and its results reached the main queue.
    /// Coalesced writes (web trail, launch stats) are not forced: call the store's `flush()` for those.
    func settle() {
        BugeyeStorage.flush()
        BugeyeStorage.flushCritical()
        BugeyeStorage.flush()
        drainMain()
    }

    /// Waits until the main queue has run everything queued on it so far.
    func drainMain() {
        let drained = expectation(description: "main queue drained")
        DispatchQueue.main.async { drained.fulfill() }
        wait(for: [drained], timeout: 30)
    }

    /// A fresh empty directory, removed when the test ends.
    func makeTempDirectory() -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("bugeye-test-\(UUID().uuidString)")
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        addTeardownBlock { try? FileManager.default.removeItem(at: url) }
        return url
    }

    /// A UserDefaults suite that starts empty and is removed when the test ends.
    func makeDefaults() -> UserDefaults {
        let name = "bugeye.tests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: name)!
        addTeardownBlock { defaults.removePersistentDomain(forName: name) }
        return defaults
    }
}
