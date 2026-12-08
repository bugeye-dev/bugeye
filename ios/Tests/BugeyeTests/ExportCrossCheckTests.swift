import XCTest
@testable import Bugeye

/// Also writes an export for `spec/tools/validate.py --documents` when `BUGEYE_EXPORT_DIR` is set.
final class ExportCrossCheckTests: XCTestCase {

    func testWritesTheDocumentsForTheSpecValidator() throws {
        let exporter = SessionExporter(
            app: SessionManifest.App(id: "com.example.shop", name: "Shop", version: "2.1", build: "77"),
            device: SessionManifest.Device(
                osVersion: "26.1", model: "iPhone17,1",
                locale: "en-IN", timeZone: "Asia/Kolkata"),
            clock: { ExportFixtures.base },
            outputDirectory: makeTempDirectory().appendingPathComponent("out"))
        let bundle = try exporter.export(
            ExportFixtures.snapshot(),
            options: SessionExportOptions(notes: "cross-check", screenshot: Data([0x89, 0x50, 0x4E, 0x47])))
        let zip = try ZipReader(url: bundle)

        let har = try jsonObject(zip.contents(of: "network.har"))
        let log = try XCTUnwrap(har["log"] as? [String: Any])
        XCTAssertEqual((log["entries"] as? [Any])?.count, 6)
        XCTAssertEqual(try jsonObject(zip.contents(of: "manifest.json"))["format"] as? String, "bugeye/session")
        XCTAssertEqual(try jsonObject(zip.contents(of: "events.json"))["format"] as? String, "bugeye/events")
        let appData = try jsonObject(zip.contents(of: "app-data.json"))
        XCTAssertEqual(appData["format"] as? String, "bugeye/app-data")
        XCTAssertEqual((appData["info"] as? [Any])?.count, 4)
        XCTAssertEqual((appData["data"] as? [Any])?.count, 1)
        let manifest = try jsonObject(zip.contents(of: "manifest.json"))
        XCTAssertTrue((manifest["files"] as? [String] ?? []).contains("app-data.json"))

        guard let path = ProcessInfo.processInfo.environment["BUGEYE_EXPORT_DIR"], !path.isEmpty else { return }
        let directory = URL(fileURLWithPath: path, isDirectory: true)
        try? FileManager.default.removeItem(at: directory)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        for name in zip.names where name != "screenshot.png" {
            try zip.contents(of: name).write(to: directory.appendingPathComponent(name))
        }
        try FileManager.default.copyItem(at: bundle, to: directory.appendingPathComponent(bundle.lastPathComponent))
        try HarExporter(masked: false).data(for: ExportFixtures.snapshot().exchanges)
            .write(to: directory.appendingPathComponent("network-unmasked.har"))
    }
}
