import XCTest
@testable import Bugeye

/// The HAR and the session bundle are written to disk as they are built.
final class StreamingExportTests: XCTestCase {

    private func streamed(_ exchanges: [HttpExchange], masked: Bool) throws -> Data {
        var data = Data()
        try HarExporter(masked: masked).write(exchanges) { data.append($0) }
        return data
    }

    // MARK: - HAR

    func testStreamedHarIsByteIdenticalToTheInMemoryOne() throws {
        let calls = ExportFixtures.snapshot().exchanges
        for masked in [true, false] {
            let expected = try HarExporter(masked: masked).data(for: calls)
            let actual = try streamed(calls, masked: masked)
            XCTAssertEqual(actual, expected, "masked: \(masked)\n\(String(decoding: actual, as: UTF8.self))")
        }
    }

    func testStreamedHarMatchesForNoCallsAndForOne() throws {
        for calls in [[], Array(ExportFixtures.snapshot().exchanges.prefix(1))] {
            XCTAssertEqual(try streamed(calls, masked: true), try HarExporter(masked: true).data(for: calls),
                           "\(calls.count) calls")
        }
    }

    func testStreamedHarKeepsTheOrderAndOddCharacters() throws {
        var calls = ExportFixtures.snapshot().exchanges
        calls.append(ExportFixtures.completed(
            ExportFixtures.exchange(url: "https://a.test/ünï/\u{1F600}?q=a%20b", at: 0.25),
            headers: ["Content-Type": "text/plain"],
            body: .captured(text: "line one\nline \"two\"\t\u{0001}/ \\ ünï", bytes: 30)))
        XCTAssertEqual(try streamed(calls, masked: false), try HarExporter(masked: false).data(for: calls))
    }

    func testAWriteErrorIsThrownNotCrashed() {
        struct Boom: Error {}
        var pieces = 0
        XCTAssertThrowsError(try HarExporter().write(ExportFixtures.snapshot().exchanges) { _ in
            pieces += 1
            if pieces == 4 { throw Boom() }
        }) { XCTAssertTrue($0 is Boom) }
    }

    func testAFailedHarFileWriteLeavesNothingBehind() throws {
        struct Boom: Error {}
        let root = makeTempDirectory().appendingPathComponent("out")
        XCTAssertThrowsError(try ExportFiles.write(named: "a.har", in: root) { handle in
            try handle.write(contentsOf: Data("{".utf8))
            throw Boom()
        })
        XCTAssertEqual((try? FileManager.default.contentsOfDirectory(atPath: root.path)) ?? [], [])
    }

    // MARK: - Zip

    func testStreamedZipEntriesReadBackWithTheRightChecksums() throws {
        let payload = Data((0..<200_000).map { UInt8($0 % 251) })
        let url = makeTempDirectory().appendingPathComponent("s.zip")
        FileManager.default.createFile(atPath: url.path, contents: nil)
        let handle = try FileHandle(forWritingTo: url)
        let writer = ZipArchive.Writer(handle: handle, modified: ExportFixtures.base)
        try writer.addEntry(name: "pieces.bin") { sink in
            for start in stride(from: 0, to: payload.count, by: 7_001) {
                try sink(payload[start..<min(start + 7_001, payload.count)])
            }
        }
        try writer.addEntry(name: "empty.txt", data: Data())
        try writer.addEntry(name: "ünï.json", data: Data("{}".utf8))
        try writer.finish()
        try handle.close()

        let zip = try ZipReader(url: url)
        XCTAssertEqual(zip.names, ["pieces.bin", "empty.txt", "ünï.json"])
        XCTAssertEqual(try zip.contents(of: "pieces.bin"), payload)
        XCTAssertEqual(try zip.contents(of: "empty.txt"), Data())
        XCTAssertEqual(zip.entries.map(\.size), [payload.count, 0, 2])
        XCTAssertEqual(zip.entries.map(\.method), [0, 0, 0])
    }

    func testCrc32CanContinueAcrossPieces() {
        let text = Data("123456789".utf8)
        let split = ZipArchive.crc32(text.suffix(4), continuing: ZipArchive.crc32(text.prefix(5)))
        XCTAssertEqual(split, 0xCBF4_3926)
    }

    // MARK: - Memory

    /// 2,000 exchanges of 512 KiB each: more than a gigabyte of HAR, written with a small footprint.
    func testExportingAThousandsOfLargeExchangesStaysNearOneExchange() throws {
        let calls = Self.largeExchanges(count: 2_000)
        let url = makeTempDirectory().appendingPathComponent("big.har")
        FileManager.default.createFile(atPath: url.path, contents: nil)
        let handle = try FileHandle(forWritingTo: url)
        let baseline = Self.footprint()
        var peak = baseline
        var written: UInt64 = 0
        try HarExporter(masked: true).write(calls) { piece in
            try handle.write(contentsOf: piece)
            written += UInt64(piece.count)
            peak = max(peak, Self.footprint())
        }
        try handle.close()
        let growth = Int64(peak) - Int64(baseline)
        print("HAR streaming: \(written >> 20) MiB written, footprint growth \(growth >> 20) MiB")
        XCTAssertGreaterThan(written, 1_000_000_000)
        XCTAssertLessThan(growth, 64 << 20, "peak growth \(growth >> 20) MiB")
    }

    func testASessionBundleOfLargeExchangesIsBuiltWithoutHoldingItWhole() throws {
        let calls = Self.largeExchanges(count: 300)
        var snapshot = SessionSnapshot()
        snapshot.exchanges = calls
        let exporter = SessionExporter(clock: { ExportFixtures.base }, outputDirectory: makeTempDirectory().appendingPathComponent("out"))
        let baseline = Self.footprint()
        var peak = baseline
        let sampler = DispatchSource.makeTimerSource(queue: .global())
        let lock = NSLock()
        sampler.schedule(deadline: .now(), repeating: .milliseconds(5))
        sampler.setEventHandler {
            let now = Self.footprint()
            lock.lock(); peak = max(peak, now); lock.unlock()
        }
        sampler.resume()
        let bundle = try exporter.export(snapshot, options: SessionExportOptions())
        sampler.cancel()
        lock.lock(); let growth = Int64(peak) - Int64(baseline); lock.unlock()
        let size = (try FileManager.default.attributesOfItem(atPath: bundle.path)[.size] as? Int) ?? 0
        print("Session bundle: \(size >> 20) MiB written, footprint growth \(growth >> 20) MiB")
        XCTAssertGreaterThan(size, 150 << 20)
        XCTAssertLessThan(growth, 64 << 20, "peak growth \(growth >> 20) MiB")

        // Still a valid bundle: the manifest comes first and the HAR entry holds every call.
        let zip = try ZipReader(data: Data(contentsOf: bundle, options: .alwaysMapped))
        XCTAssertEqual(zip.names.first, "manifest.json")
        XCTAssertTrue(zip.names.contains("network.har"))
        XCTAssertGreaterThan(try XCTUnwrap(zip.entries.first { $0.name == "network.har" }).size, 150 << 20)
    }

    // MARK: - Helpers

    /// Every exchange shares one body string, so the fixtures themselves stay small in memory.
    private static func largeExchanges(count: Int) -> [HttpExchange] {
        let text = String(repeating: "abcdefgh", count: 512 * 1024 / 8)
        return (0..<count).map { index in
            ExportFixtures.completed(ExportFixtures.exchange(url: "https://a.test/big/\(index)", at: TimeInterval(index)),
                                     headers: ["Content-Type": "text/plain"],
                                     body: .captured(text: text, bytes: text.utf8.count))
        }
    }

    /// Physical memory footprint of this process, in bytes.
    private static func footprint() -> UInt64 {
        var info = task_vm_info_data_t()
        var count = mach_msg_type_number_t(MemoryLayout<task_vm_info_data_t>.size / MemoryLayout<integer_t>.size)
        let result = withUnsafeMutablePointer(to: &info) {
            $0.withMemoryRebound(to: integer_t.self, capacity: Int(count)) {
                task_info(mach_task_self_, task_flavor_t(TASK_VM_INFO), $0, &count)
            }
        }
        return result == KERN_SUCCESS ? info.phys_footprint : 0
    }
}
