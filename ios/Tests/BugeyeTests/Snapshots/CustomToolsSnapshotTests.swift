import SwiftUI
import XCTest

@testable import Bugeye

final class CustomToolsSnapshotTests: SnapshotTestCase {
    private struct NotLoaded: LocalizedError {
        var errorDescription: String? { "Profile not loaded yet" }
    }

    override func tearDown() {
        ToolRegistry.shared.removeAll()
        FormDrafts.shared.clear()
        ToolRuns.shared.states.keys.forEach { ToolRuns.shared.set($0, nil) }
        super.tearDown()
    }

    private func registerAccount() {
        Bugeye.registerInfo("user-id", title: "User ID", section: "Account") { "u_48213" }
        Bugeye.registerInfo("push-token", title: "Push token", section: "Account", secret: true) {
            "e3b0c44298fc1c149afbf4c8996fb924"
        }
        Bugeye.registerInfo("plan", title: "Plan", section: "Account") { throw NotLoaded() }
        Bugeye.registerAction(
            "logout", title: "Log out test user", section: "Account", confirm: "Log out?", destructive: true
        ) { "Logged out" }
        Bugeye.registerAction("sync", title: "Sync the cart", section: "Account") { nil }
        Bugeye.registerAction("reindex", title: "Rebuild the search index", section: "Account") { nil }
        Bugeye.registerChoice(
            "env", title: "Environment", options: ["Production", "Staging", "Local"], section: "Account",
            note: "Restart the app to apply", current: { "Staging" }
        ) { _ in }
        ToolRuns.shared.set("logout", .finished(.init(succeeded: true, message: "Logged out")))
        ToolRuns.shared.set("sync", .finished(.init(succeeded: false, message: "The network connection was lost.")))
        ToolRuns.shared.set("reindex", .running(since: Date().addingTimeInterval(-45)))
    }

    private func registerHome() {
        Bugeye.registerInfo("user-id", title: "User ID", section: "Account") { "u_48213" }
        Bugeye.registerAction("logout", title: "Log out test user", section: "Account") { nil }
        Bugeye.registerChoice("env", title: "Environment", options: ["Production", "Staging"], current: { nil }) { _ in
        }
        Bugeye.registerAction("reset-onboarding", title: "Reset onboarding", section: "Debug") { nil }
        Bugeye.registerSessionData("cart", title: "Cart") { "{}" }
    }

    /// The page reads on its first frame, which the snapshot takes at once; so read before it.
    private func readAccount() -> SectionReads {
        let reads = SectionReads(reading: ToolRegistry.shared.sections.first { $0.title == "Account" }?.items ?? [])
        let done = expectation(description: "read")
        func poll() {
            if reads.reads.values.contains(.loading) {
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.01, execute: poll)
            } else {
                done.fulfill()
            }
        }
        poll()
        wait(for: [done], timeout: 5)
        return reads
    }

    func testHomeWithYourTools() {
        registerHome()
        assertScreen(
            RootView(onClose: {}), named: "homeYourTools", wrapped: false, styles: [.light, .dark], height: 1000)
    }

    func testHomeWithYourToolsAtTheLargestText() {
        registerHome()
        assertScreen(
            RootView(onClose: {}).environment(\.dynamicTypeSize, .accessibility5), named: "homeYourToolsLargestText",
            wrapped: false, height: 2400)
    }

    func testSectionWithResults() {
        registerAccount()
        assertScreen(
            ToolSectionView(title: "Account", reads: readAccount()), named: "toolSection", styles: [.light, .dark],
            height: 960)
    }

    func testSectionAtTheLargestText() {
        registerAccount()
        assertScreen(
            ToolSectionView(title: "Account", reads: readAccount()).environment(\.dynamicTypeSize, .accessibility5),
            named: "toolSectionLargestText", height: 2600)
    }

    private func registerReschedule() -> FormLaunch {
        Bugeye.registerForm(
            "reschedule", title: "Reschedule order", section: "Orders",
            fields: [
                .text("order-id", label: "Order ID", required: true),
                .dateTime("start", label: "New start", required: true),
                .choice("length", label: "Length", options: ["30 min", "1 hour", "2 hours"], default: "1 hour"),
                .number("fee", label: "Change fee"),
                .date("reply-by", label: "Reply by"),
                .toggle("notify", label: "Notify the customer", default: true),
                .text("note", label: "Note", placeholder: "Shown to the customer", multiline: true)
            ]
        ) { _ in .success() }
        ToolRuns.shared.set(
            "reschedule",
            .finished(
                .init(
                    succeeded: true, message: "Moved order 42",
                    body: #"{"orderId":"42","start":"2026-12-10T18:30:00Z","length":"1 hour","notified":true}"#)))
        return FormLaunch(
            formId: "reschedule", prefill: ["order-id": "42", "start": "2026-12-10T18:30:00Z"],
            note: .filled(from: "GET /v1/orders/42"))
    }

    func testFormWithAResult() {
        let launch = registerReschedule()
        assertScreen(
            ToolFormView(formId: "reschedule", launch: launch), named: "toolForm", styles: [.light, .dark],
            // The system date picker's pills render a few pixels apart between Xcode versions.
            height: 1500, precision: 0.99)
    }

    func testFormAtTheLargestText() {
        let launch = registerReschedule()
        assertScreen(
            ToolFormView(formId: "reschedule", launch: launch).environment(\.dynamicTypeSize, .accessibility5),
            named: "toolFormLargestText", height: 4200)
    }

    private func registerRefund() -> HttpExchange {
        let call = SnapshotFixtures.detailCall()
        TrafficLog.shared.insert(call)
        Bugeye.registerForm("refund", title: "Refund order", fields: [.text("order-id", label: "Order ID")]) { _ in
            .success()
        }
        Bugeye.registerCallAction(
            "refund-call", title: "Refund this order", form: "refund", matches: { $0.url.path.hasSuffix("/checkout") }
        ) { _ in [:] }
        return call
    }

    func testCallDetailWithACallAction() {
        let call = registerRefund()
        assertScreen(
            ExchangeDetailView(transactionId: call.id, callActions: ["refund-call"]), named: "callDetailCallAction",
            styles: [.light, .dark])
    }

    func testCallDetailWithACallActionAtTheLargestText() {
        let call = registerRefund()
        assertScreen(
            ExchangeDetailView(transactionId: call.id, callActions: ["refund-call"])
                .environment(\.dynamicTypeSize, .accessibility5),
            named: "callDetailCallActionLargestText")
    }

    func testAScreenKeepsTheAppsLook() {
        Bugeye.registerScreen("palette", title: "Colour palette", section: "Design") { _ in
            List {
                Section("Swatches") {
                    Label("Teal", systemImage: "circle.fill")
                    Toggle("High contrast", isOn: .constant(true))
                    Button("Show the hex") {}
                }
            }
        }
        assertScreen(
            ToolScreenView(id: "palette").tint(BugeyeTheme.accentText), named: "toolScreen", styles: [.light, .dark],
            height: 560)
    }
}
