import XCTest

@testable import Bugeye

final class AppDataExportTests: XCTestCase {
    private struct Boom: Error {}

    private final class Counter: @unchecked Sendable {
        private let lock = NSLock()
        private var count = 0
        var value: Int {
            lock.lock()
            defer { lock.unlock() }
            return count
        }
        func add() {
            lock.lock()
            count += 1
            lock.unlock()
        }
    }

    private func document(_ tools: [ToolItem], masked: Bool = true) throws -> AppDataDocument {
        try XCTUnwrap(AppDataExporter.document(for: tools, masked: masked))
    }

    func testNothingToExportWritesNoFile() {
        let tools = [
            ToolItem(
                id: "logout", title: "Log out", section: "App", kind: .action(confirm: nil, destructive: false) { nil })
        ]
        XCTAssertNil(AppDataExporter.document(for: tools, masked: true))
        XCTAssertNil(AppDataExporter.document(for: [], masked: true))
    }

    func testAMaskedExport() throws {
        let document = try document(ExportFixtures.tools())
        XCTAssertEqual(
            document.info,
            [
                .init(id: "user-id", section: "Account", title: "User ID", value: "u_48213"),
                .init(id: "push-token", section: "Account", title: "Push token", value: "••••", masked: true),
                .init(id: "auth-token", section: "Account", title: "Session", value: "••••", masked: true),
                .init(id: "region", section: "App", title: "Region", value: nil)
            ])
        XCTAssertEqual(document.choices, [.init(id: "env", section: "App", title: "Environment", value: "Staging")])
        XCTAssertEqual(
            document.data,
            [
                .init(
                    id: "cart", title: "Cart", contentType: "application/json",
                    body: #"{"items":2,"accessToken":"••••"}"#)
            ])
    }

    func testIncludingSecretsStillMasksASecretInfo() throws {
        let document = try document(ExportFixtures.tools(), masked: false)
        XCTAssertEqual(document.info[1].value, "••••")
        XCTAssertEqual(document.info[1].masked, true)
        XCTAssertEqual(document.info[2].value, "t-1", "a sensitive name alone is the export's choice")
        XCTAssertNil(document.info[2].masked)
        XCTAssertEqual(document.data[0].body, #"{"items":2,"accessToken":"a-1"}"#)
    }

    func testASecretIsNeverRead() throws {
        let reads = Counter()
        let secret = ToolItem(
            id: "push-token", title: "Push token", section: "App",
            kind: .info(secret: true) {
                reads.add()
                return "token"
            })
        _ = try document([secret], masked: false)
        XCTAssertEqual(reads.value, 0)
    }

    func testFailuresCarryAnError() throws {
        let tools = [
            ToolItem(id: "a", title: "A", section: "App", kind: .info(secret: false) { throw Boom() }),
            ToolItem(
                id: "b", title: "B", section: "App",
                kind: .choice(options: [], note: nil, current: { throw Boom() }, select: { _ in })),
            ToolItem(
                id: "big", title: "Big", section: nil,
                kind: .sessionData(contentType: "text/plain") {
                    String(repeating: "x", count: AppDataExporter.bodyLimit + 1)
                }),
            ToolItem(
                id: "edge", title: "Edge", section: nil,
                kind: .sessionData(contentType: "text/plain") {
                    String(repeating: "é", count: AppDataExporter.bodyLimit / 2)
                }),
            ToolItem(
                id: "bad", title: "Bad", section: nil, kind: .sessionData(contentType: "text/plain") { throw Boom() })
        ]
        let document = try document(tools)
        XCTAssertEqual(document.info, [.init(id: "a", section: "App", title: "A", value: nil, error: "failed")])
        XCTAssertEqual(document.choices, [.init(id: "b", section: "App", title: "B", value: nil, error: "failed")])
        XCTAssertEqual(document.data.map(\.error), ["too-large", nil, "failed"])
        XCTAssertNil(document.data[0].body)
        XCTAssertEqual(document.data[1].body?.utf8.count, AppDataExporter.bodyLimit, "exactly 256 KiB is kept")
    }

    func testSlowValuesTimeOutTogetherInAboutTwoSeconds() throws {
        let slow: @Sendable () async throws -> String? = {
            try await Task.sleep(nanoseconds: 10_000_000_000)
            return "late"
        }
        let tools = [
            ToolItem(id: "a", title: "A", section: "App", kind: .info(secret: false, value: slow)),
            ToolItem(
                id: "b", title: "B", section: "App",
                kind: .choice(options: [], note: nil, current: slow, select: { _ in })),
            ToolItem(id: "c", title: "C", section: nil, kind: .sessionData(contentType: "text/plain", data: slow))
        ]
        let started = Date()
        let document = try document(tools)
        XCTAssertLessThan(Date().timeIntervalSince(started), 3.5)
        XCTAssertEqual(document.info.first?.error, "timeout")
        XCTAssertEqual(document.choices.first?.error, "timeout")
        XCTAssertEqual(document.data.first?.error, "timeout")
    }

    func testTheFileHasEveryArrayAndExplicitNulls() throws {
        let tools = [ToolItem(id: "region", title: "Region", section: "App", kind: .info(secret: false) { nil })]
        let data = try XCTUnwrap(AppDataExporter.data(for: tools, masked: true))
        let json = try jsonObject(data)
        XCTAssertEqual(json["format"] as? String, "bugeye/app-data")
        XCTAssertEqual(json["version"] as? Int, 1)
        XCTAssertEqual((json["choices"] as? [Any])?.count, 0)
        XCTAssertEqual((json["data"] as? [Any])?.count, 0)
        let info = try XCTUnwrap((json["info"] as? [[String: Any]])?.first)
        XCTAssertTrue(info["value"] is NSNull, "value is written even when null")
        XCTAssertNil(info["masked"])
    }
}
