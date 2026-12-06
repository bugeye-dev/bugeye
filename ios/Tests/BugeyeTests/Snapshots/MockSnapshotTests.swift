import XCTest

@testable import Bugeye

final class MockSnapshotTests: SnapshotTestCase {
    private func newRule() -> MockRule {
        MockRule(
            name: "", url: .init(type: .contains, value: ""),
            action: .respond(status: 200, headers: [], body: ""))
    }

    func testRulesEmpty() {
        assertScreen(MockListView().bugeyeScreen(title: "Mock rules"), named: "rulesEmpty")
    }

    func testRulesList() {
        MockBook.shared.append(SnapshotFixtures.rules())
        assertScreen(MockListView().bugeyeScreen(title: "Mock rules"), named: "rulesList")
    }

    func testEditorNewRule() {
        assertScreen(MockEditorView(rule: newRule(), onSave: { _ in }), named: "editorNewRule")
    }

    func testEditorWithValues() {
        assertScreen(MockEditorView(rule: SnapshotFixtures.rules()[0], onSave: { _ in }), named: "editorWithValues")
    }
}
