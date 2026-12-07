import XCTest
@testable import Bugeye

extension XCTestCase {
    /// Waits for Bugeye's I/O queues and the main-queue hops after them.
    /// Coalesced writes aren't forced: call the store's `flush()` for those.
    /// Call it before reading a new `FlagBoard` or `MockBook`: a read waits at most a second for the load.
    func settle() {
        BugeyeStorage.flush()
        BugeyeStorage.flushCritical()
        BugeyeStorage.flush()
        drainMain()
    }

    func drainMain() {
        let drained = expectation(description: "main queue drained")
        DispatchQueue.main.async { drained.fulfill() }
        wait(for: [drained], timeout: 30)
    }

    /// Fresh empty directory, deleted after the test.
    func makeTempDirectory() -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("bugeye-test-\(UUID().uuidString)")
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        addTeardownBlock { try? FileManager.default.removeItem(at: url) }
        return url
    }

    /// Empty UserDefaults suite, deleted after the test.
    func makeDefaults() -> UserDefaults {
        let name = "bugeye.tests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: name)!
        addTeardownBlock { defaults.removePersistentDomain(forName: name) }
        return defaults
    }
}
