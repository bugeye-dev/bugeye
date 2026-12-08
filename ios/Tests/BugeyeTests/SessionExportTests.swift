import XCTest
@testable import Bugeye

final class SessionExportTests: XCTestCase {

    private let app = SessionManifest.App(id: "com.example.shop", name: "Shop App", version: "2.1", build: "77")
    private let device = SessionManifest.Device(
        osVersion: "26.1", model: "iPhone17,1", locale: "en-IN", timeZone: "Asia/Kolkata")

    private func exporter() -> SessionExporter {
        SessionExporter(
            app: app, device: device, clock: { ExportFixtures.base },
            outputDirectory: makeTempDirectory().appendingPathComponent("out"))
    }

    private func manifest(_ zip: ZipReader) throws -> [String: Any] {
        try jsonObject(zip.contents(of: "manifest.json"))
    }

    func testBundleHoldsTheManifestAndEveryDocumentAtTheRoot() throws {
        let url = try exporter().export(
            ExportFixtures.snapshot(), options: SessionExportOptions(screenshot: Data([0x89, 0x50])))
        let zip = try ZipReader(url: url)
        XCTAssertEqual(
            zip.names,
            [
                "manifest.json", "app-data.json", "crashes.jsonl", "events.json", "flags.json", "launch-stats.json",
                "mock-rules.json", "network.har", "screenshot.png", "web-trail.json"
            ])
        XCTAssertFalse(zip.names.contains { $0.contains("/") }, "nothing is nested under a folder")
        XCTAssertEqual(try zip.contents(of: "screenshot.png"), Data([0x89, 0x50]))
    }

    func testManifestFields() throws {
        let url = try exporter().export(
            ExportFixtures.snapshot(), options: SessionExportOptions(notes: "checkout hangs"))
        let zip = try ZipReader(url: url)
        let manifest = try self.manifest(zip)
        XCTAssertEqual(manifest["format"] as? String, "bugeye/session")
        XCTAssertEqual(manifest["version"] as? Int, 1)
        XCTAssertEqual(manifest["createdAt"] as? Int64, SpecJSON.milliseconds(ExportFixtures.base))
        XCTAssertEqual(manifest["bugeyeVersion"] as? String, Bugeye.version)
        XCTAssertEqual(Bugeye.version, "0.1.0-alpha05")
        XCTAssertEqual(manifest["notes"] as? String, "checkout hangs")
        let app = try XCTUnwrap(manifest["app"] as? [String: String])
        XCTAssertEqual(app, ["id": "com.example.shop", "name": "Shop App", "version": "2.1", "build": "77"])
        let device = try XCTUnwrap(manifest["device"] as? [String: String])
        XCTAssertEqual(
            device,
            [
                "platform": "ios", "osVersion": "26.1", "model": "iPhone17,1",
                "locale": "en-IN", "timeZone": "Asia/Kolkata"
            ])
        XCTAssertEqual(
            Set(try XCTUnwrap(manifest["files"] as? [String])), Set(zip.names).subtracting(["manifest.json"]))
    }

    func testTheDeviceLocaleIsBcp47() {
        let locale = SessionManifest.Device.current().locale ?? ""
        XCTAssertFalse(locale.isEmpty)
        XCTAssertFalse(locale.contains("_"), locale)
    }

    func testNotesAndScreenshotAreOptional() throws {
        let zip = try ZipReader(url: try exporter().export(ExportFixtures.snapshot(), options: SessionExportOptions()))
        XCTAssertNil(try manifest(zip)["notes"])
        XCTAssertFalse(zip.names.contains("screenshot.png"))
        XCTAssertFalse((try manifest(zip)["files"] as? [String] ?? []).contains("screenshot.png"))
    }

    func testMaskedReflectsTheSecretsToggle() throws {
        let masked = try ZipReader(
            url: try exporter().export(ExportFixtures.snapshot(), options: SessionExportOptions()))
        XCTAssertEqual(try manifest(masked)["masked"] as? Bool, true)
        let maskedHar = String(decoding: try masked.contents(of: "network.har"), as: UTF8.self)
        XCTAssertFalse(maskedHar.contains("live-secret"))
        XCTAssertFalse(String(decoding: try masked.contents(of: "events.json"), as: UTF8.self).contains("t-1"))

        let open = try ZipReader(
            url: try exporter().export(
                ExportFixtures.snapshot(),
                options: SessionExportOptions(includeSecrets: true)))
        XCTAssertEqual(try manifest(open)["masked"] as? Bool, false)
        XCTAssertTrue(String(decoding: try open.contents(of: "network.har"), as: UTF8.self).contains("live-secret"))
        XCTAssertTrue(String(decoding: try open.contents(of: "events.json"), as: UTF8.self).contains("t-1"))
    }

    func testTheWebTrailNeverCarriesTokensEvenWithSecretsOn() throws {
        let zip = try ZipReader(
            url: try exporter().export(
                ExportFixtures.snapshot(),
                options: SessionExportOptions(includeSecrets: true)))
        let text = String(decoding: try zip.contents(of: "web-trail.json"), as: UTF8.self)
        for secret in ["web-secret", "zzz", "ls-secret"] { XCTAssertFalse(text.contains(secret), secret) }
    }

    func testFileNameIsAppNameAndTimestamp() throws {
        let url = try exporter().export(SessionSnapshot(), options: SessionExportOptions())
        XCTAssertNotNil(
            url.lastPathComponent.range(of: #"^Shop-App-\d{8}-\d{6}\.bugeye$"#, options: .regularExpression),
            url.lastPathComponent)
    }

    func testEventsDocumentMapsBothEventKinds() throws {
        let zip = try ZipReader(url: try exporter().export(ExportFixtures.snapshot(), options: SessionExportOptions()))
        let document = try jsonObject(zip.contents(of: "events.json"))
        XCTAssertEqual(document["format"] as? String, "bugeye/events")
        XCTAssertEqual(document["version"] as? Int, 1)
        let events = try XCTUnwrap(document["events"] as? [[String: Any]])
        XCTAssertEqual(events.map { $0["name"] as? String }, ["Home", "checkout_started", "Tap"], "oldest first")
        XCTAssertEqual(events[0]["category"] as? String, "screen")
        XCTAssertNil(events[1]["category"], "the default kind is omitted")
        XCTAssertEqual(events[1]["source"] as? String, "app")
        XCTAssertEqual((events[1]["properties"] as? [String: String])?["authToken"], "••••")
        let deliveries = try XCTUnwrap(events[1]["deliveries"] as? [[String: Any]])
        XCTAssertEqual(deliveries[1]["status"] as? String, "notSent")
        XCTAssertEqual(deliveries[1]["droppedKeys"] as? [String], ["plan"])
        XCTAssertEqual(events[2]["source"] as? String, "mixpanel")
        let meta = try XCTUnwrap(events[2]["meta"] as? [String: Any])
        XCTAssertEqual(meta["distinctId"] as? String, "u-9")
        XCTAssertEqual(meta["isAutomatic"] as? Bool, false)
        XCTAssertEqual((events[2]["properties"] as? [String: String]), ["button": "buy"])
    }

    func testCrashesFileIsAJsonLinesLogOldestFirst() throws {
        let zip = try ZipReader(url: try exporter().export(ExportFixtures.snapshot(), options: SessionExportOptions()))
        let lines = String(decoding: try zip.contents(of: "crashes.jsonl"), as: UTF8.self).split(separator: "\n")
        XCTAssertEqual(lines.count, 3)
        XCTAssertEqual(lines[0], #"{"format":"bugeye/crash-log","version":1}"#)
        XCTAssertTrue(lines[1].contains("opened cart"))
        XCTAssertTrue(lines[2].contains("URLError"))
    }

    func testCrc32MatchesTheStandardCheckValue() {
        XCTAssertEqual(ZipArchive.crc32(Data("123456789".utf8)), 0xCBF4_3926)
        XCTAssertEqual(ZipArchive.crc32(Data()), 0)
    }

    func testZipRoundTripsEntriesWithTheRightChecksums() throws {
        let payload = Data((0..<5000).map { UInt8($0 % 251) })
        let data = try ZipArchive.data(
            for: [
                .init(name: "a.bin", data: payload), .init(name: "empty.txt", data: Data()),
                .init(name: "ünï.json", data: Data("{}".utf8))
            ], modified: ExportFixtures.base)
        let zip = try ZipReader(data: data)
        XCTAssertEqual(zip.names, ["a.bin", "empty.txt", "ünï.json"])
        XCTAssertEqual(try zip.contents(of: "a.bin"), payload)
        XCTAssertEqual(try zip.contents(of: "empty.txt"), Data())
        XCTAssertEqual(try zip.contents(of: "ünï.json"), Data("{}".utf8))
        XCTAssertEqual(zip.entries.map(\.method), [0, 0, 0], "stored")
    }

    func testEveryEntryReadsBackAtItsRecordedSize() throws {
        let url = try exporter().export(ExportFixtures.snapshot(), options: SessionExportOptions())
        let zip = try ZipReader(url: url)
        for entry in zip.entries {
            let data = try zip.contents(of: entry.name)
            XCTAssertEqual(data.count, entry.size, entry.name)
        }
    }
}
