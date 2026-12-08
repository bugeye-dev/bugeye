import XCTest

@testable import Bugeye

final class CallActionsTests: XCTestCase {
    private struct Broken: LocalizedError {
        var errorDescription: String? { "No order id in the URL" }
    }

    private let form = ToolItem(
        id: "reschedule", title: "Reschedule", section: "Orders",
        kind: .form(ToolForm(fields: [.text("order-id", label: "Order ID")], submitLabel: "Submit") { _ in .success() })
    )

    private func action(
        _ id: String, form: String = "reschedule", matches: @escaping @Sendable (CallInfo) async throws -> Bool,
        prefill: @escaping @Sendable (CallInfo) async throws -> [String: String] = { _ in [:] }
    ) -> ToolItem {
        ToolItem(id: id, title: id, section: nil, kind: .callAction(form: form, matches: matches, prefill: prefill))
    }

    private func call() throws -> CallInfo {
        let exchange = ExportFixtures.completed(
            ExportFixtures.exchange(
                "POST", url: "https://api.example.test/v1/orders/42?expand=items",
                headers: ["Authorization": "Bearer live-secret"],
                body: .captured(text: #"{"slot":"am"}"#, bytes: 13)),
            status: 201, body: .binary(bytes: 4, base64: "iVBORw=="))
        return try XCTUnwrap(CallInfo(exchange))
    }

    func testCallInfoIsTheCallUnmasked() throws {
        let info = try call()
        XCTAssertEqual(info.method, "POST")
        XCTAssertEqual(info.url.absoluteString, "https://api.example.test/v1/orders/42?expand=items")
        XCTAssertEqual(info.status, 201)
        XCTAssertEqual(info.requestHeaders["Authorization"], "Bearer live-secret")
        XCTAssertEqual(info.requestHeaders["authorization"], "Bearer live-secret", "lookups ignore case")
        XCTAssertEqual(info.requestBody, #"{"slot":"am"}"#)
        XCTAssertNil(info.responseBody, "binary")
        XCTAssertFalse(info.bodyTruncated)
    }

    func testRepeatedHeadersAreJoined() {
        let joined = CallInfo.joined([
            HeaderPair(name: "Set-Cookie", value: "a=1"), HeaderPair(name: "set-cookie", value: "b=2"),
            HeaderPair(name: "Accept", value: "*/*")
        ])
        XCTAssertEqual(joined.all, ["Set-Cookie": "a=1, b=2", "Accept": "*/*"])
        XCTAssertEqual(joined["SET-COOKIE"], "a=1, b=2")
        XCTAssertNil(joined["Cookie"])
    }

    func testNoResponseHasNoStatusAndATooLargeBodyIsTruncated() throws {
        var failed = ExportFixtures.exchange(url: "https://api.example.test/v1/feed")
        failed.state = .failed
        let info = try XCTUnwrap(CallInfo(failed))
        XCTAssertNil(info.status)
        XCTAssertNil(info.requestBody)

        let large = ExportFixtures.completed(
            ExportFixtures.exchange(url: "https://api.example.test/v1/feed"), body: .tooLarge(bytes: 2_000_000))
        XCTAssertTrue(try XCTUnwrap(CallInfo(large)).bodyTruncated)
        let image = ExportFixtures.completed(
            ExportFixtures.exchange(url: "https://cdn.example.test/a.png"),
            body: .binary(bytes: 340_000, base64: nil, reason: "not kept: image/png"))
        XCTAssertTrue(try XCTUnwrap(CallInfo(image)).bodyTruncated)
    }

    func testOnlyMatchingActionsWithARegisteredFormShowInOrder() async throws {
        let tools = [
            form,
            action("yes", matches: { $0.url.path.contains("/orders/") }),
            action("no", matches: { _ in false }),
            action("throws", matches: { _ in throw Broken() }),
            action("no-form", form: "missing", matches: { _ in true }),
            action("also", matches: { $0.method == "POST" })
        ]
        let matched = await CallActions.matching(try call(), among: tools)
        XCTAssertEqual(matched.map(\.id), ["yes", "also"])
    }

    func testAMatcherSlowerThan500msIsLeftOut() async throws {
        let slow = action("slow") { _ in
            try await Task.sleep(nanoseconds: 2_000_000_000)
            return true
        }
        let started = Date()
        let matched = await CallActions.matching(try call(), among: [form, slow])
        XCTAssertTrue(matched.isEmpty)
        XCTAssertLessThan(Date().timeIntervalSince(started), 1.5)
    }

    func testPrefillOpensTheFormWithItsValues() async throws {
        let open = action("open", matches: { _ in true }) { call in ["order-id": call.url.lastPathComponent] }
        let launch = await CallActions.launch(open, for: try call())
        XCTAssertEqual(launch?.formId, "reschedule")
        XCTAssertEqual(launch?.prefill, ["order-id": "42"])
        XCTAssertEqual(launch?.note, .filled(from: "POST /v1/orders/42"))
    }

    func testAPrefillSlowerThanTwoSecondsOpensTheDefaults() async throws {
        let open = action("open", matches: { _ in true }) { _ in
            try await Task.sleep(nanoseconds: 10_000_000_000)
            return ["order-id": "late"]
        }
        let launch = await CallActions.launch(open, for: try call())
        XCTAssertNil(launch?.prefill)
        XCTAssertEqual(launch?.note, .failed("Timed out"))
    }

    func testAThrowingPrefillOpensTheDefaultsWithTheError() async throws {
        let open = action("open", matches: { _ in true }) { _ in throw Broken() }
        let launch = await CallActions.launch(open, for: try call())
        XCTAssertEqual(launch?.formId, "reschedule")
        XCTAssertNil(launch?.prefill)
        XCTAssertEqual(launch?.note, .failed("No order id in the URL"))
    }

    func testAFormFromACallStartsFromItsDefaultsAndTheSectionFromWhatWasTyped() {
        defer {
            ToolRegistry.shared.removeAll()
            FormDrafts.shared.clear()
        }
        Bugeye.registerForm(
            "reschedule", title: "Reschedule",
            fields: [.text("order-id", label: "Order ID"), .toggle("notify", label: "Notify", default: true)]
        ) { _ in .success() }
        let typed = FormModel(formId: "reschedule", launch: nil)
        typed.values["notify"] = "false"
        XCTAssertEqual(FormModel(formId: "reschedule", launch: nil).values["notify"], "false")
        let fromCall = FormModel(
            formId: "reschedule", launch: FormLaunch(formId: "reschedule", prefill: ["order-id": "42"]))
        XCTAssertEqual(fromCall.values, ["order-id": "42", "notify": "true"])
    }
}
