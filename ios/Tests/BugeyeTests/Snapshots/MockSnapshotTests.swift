import XCTest

@testable import Bugeye

final class MockSnapshotTests: SnapshotTestCase {
    private func newRule() -> MockRule {
        MockRule(
            name: "", url: .init(type: .contains, value: ""),
            action: .respond(status: 200, headers: [], body: ""))
    }

    func testRulesEmpty() {
        assertScreen(MockListView(), named: "rulesEmpty")
    }

    func testRulesList() {
        MockBook.shared.append(SnapshotFixtures.rules())
        assertScreen(MockListView(), named: "rulesList")
    }

    func testEditorNewRule() {
        assertScreen(MockEditorView(rule: newRule(), onSave: { _ in }), named: "editorNewRule")
    }

    func testEditorWithValues() {
        assertScreen(MockEditorView(rule: SnapshotFixtures.rules()[0], onSave: { _ in }), named: "editorWithValues")
    }

    func testBodyEditorWithAnError() {
        let body = """
            {
              "orderId": "o-9921",
              "items": [{ "id": "p-101", "qty": 2 } { "id": "p-204", "qty": 1 }],
              "shipping": {
                "method": "standard",
                "address": "221B Baker Street, London NW1 6XE, United Kingdom",
                "eta": "2026-12-09"
              },
              "paid": true,
              "coupon": null
            }
            """
        assertScreen(
            PayloadEditorView(text: .constant(body), onDone: {}), named: "bodyEditorError", styles: [.light, .dark])
    }
}
