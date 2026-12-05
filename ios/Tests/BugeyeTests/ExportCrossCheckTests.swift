import XCTest
@testable import Bugeye

/// Writes a realistic export for `spec/tools/validate.py --documents` when `BUGEYE_EXPORT_DIR` is set,
/// and always asserts the shape in Swift too.
final class ExportCrossCheckTests: XCTestCase {

    func testWritesTheDocumentsForTheSpecValidator() throws {
        let exporter = SessionExporter(app: SessionManifest.App(id: "com.example.shop", name: "Shop", version: "2.1", build: "77"),
                                       device: SessionManifest.Device(osVersion: "26.1", model: "iPhone17,1",
                                                                      locale: "en_IN", timeZone: "Asia/Kolkata"),
                                       clock: { ExportFixtures.base },
                                       outputDirectory: makeTempDirectory().appendingPathComponent("out"))
        let bundle = try exporter.export(ExportFixtures.snapshot(),
                                         options: SessionExportOptions(notes: "cross-check", screenshot: Data([0x89, 0x50, 0x4E, 0x47])))
        let zip = try ZipReader(url: bundle)

        // Swift-side structure, always.
        let har = try jsonObject(zip.contents(of: "network.har"))
        let log = try XCTUnwrap(har["log"] as? [String: Any])
        XCTAssertEqual((log["entries"] as? [Any])?.count, 6)
        XCTAssertEqual(try jsonObject(zip.contents(of: "manifest.json"))["format"] as? String, "bugeye/session")
        XCTAssertEqual(try jsonObject(zip.contents(of: "events.json"))["format"] as? String, "bugeye/events")

        guard let path = ProcessInfo.processInfo.environment["BUGEYE_EXPORT_DIR"], !path.isEmpty else { return }
        let directory = URL(fileURLWithPath: path, isDirectory: true)
        try? FileManager.default.removeItem(at: directory)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        for name in zip.names where name != "screenshot.png" {
            try zip.contents(of: name).write(to: directory.appendingPathComponent(name))
        }
        // The bundle itself, so the system `unzip -t` can check it too.
        try FileManager.default.copyItem(at: bundle, to: directory.appendingPathComponent(bundle.lastPathComponent))
        // An unmasked HAR too: the validator must accept both.
        try HarExporter(masked: false).data(for: ExportFixtures.snapshot().exchanges)
            .write(to: directory.appendingPathComponent("network-unmasked.har"))
    }
}
