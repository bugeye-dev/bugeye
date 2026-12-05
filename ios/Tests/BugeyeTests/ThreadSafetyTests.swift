import XCTest
@testable import Bugeye

final class ThreadSafetyTests: XCTestCase {

    private static let threads = 16
    private static let eventsPerThread = 20
    private static let errorsPerThread = 3
    private static let breadcrumbsPerThread = 5

    func testLoggingAndFlagsFromManyBackgroundThreads() {
        let tag = UUID().uuidString
        let flagKey = "threads-\(tag)"
        Bugeye.registerFlags([Flag(key: flagKey, title: "T", defaultEnabled: true)])
        let readsOfAnImpossibleValue = NSLock()
        var unexpected = 0

        let finished = DispatchGroup()
        for worker in 0..<Self.threads {
            finished.enter()
            let thread = Thread {
                for index in 0..<Self.eventsPerThread {
                    Bugeye.logEvent("evt-\(tag)", properties: ["worker": worker, "index": index])
                    Bugeye.setGlobalProperties(["worker": worker])
                    Bugeye.setFlag(flagKey, enabled: index.isMultiple(of: 2))
                    _ = Bugeye.isEnabled(flagKey)
                    _ = Bugeye.isEnabled("never-registered-\(tag)")
                }
                for index in 0..<Self.errorsPerThread {
                    Bugeye.logError(NSError(domain: "threads", code: index), message: "err-\(tag)")
                    Bugeye.logError(type: "T", message: "err-\(tag)", stackTrace: nil)
                }
                for index in 0..<Self.breadcrumbsPerThread {
                    Bugeye.leaveBreadcrumb("crumb-\(tag)-\(worker)-\(index)")
                }
                if Bugeye.isEnabled("never-registered-\(tag)") {
                    readsOfAnImpossibleValue.lock(); unexpected += 1; readsOfAnImpossibleValue.unlock()
                }
                finished.leave()
            }
            thread.start()
        }
        XCTAssertEqual(finished.wait(timeout: .now() + 60), .success)
        settle()

        XCTAssertEqual(unexpected, 0)
        XCTAssertEqual(
            EventLog.shared.records.filter { $0.name == "evt-\(tag)" }.count,
            Self.threads * Self.eventsPerThread)
        let records = CrashLog.shared.records
        XCTAssertEqual(
            records.filter { $0.message == "err-\(tag)" }.count,
            Self.threads * Self.errorsPerThread * 2)
        XCTAssertEqual(
            records.filter { $0.kind == .breadcrumb && ($0.message ?? "").hasPrefix("crumb-\(tag)") }.count,
            Self.threads * Self.breadcrumbsPerThread)
        XCTAssertNotNil(GlobalProperties.shared.values)
    }
}
