import XCTest

@testable import Bugeye

final class HomeLayoutSnapshotTests: SnapshotTestCase {
    override func tearDown() {
        ToolRegistry.shared.removeAll()
        super.tearDown()
    }

    private func registerSections() {
        Bugeye.registerAction("logout", title: "Log out test user", section: "Account") { nil }
        Bugeye.registerAction("reset-onboarding", title: "Reset onboarding", section: "Debug") { nil }
        Bugeye.registerAction("refund", title: "Refund the last order", section: "Orders") { nil }
        Bugeye.registerSection("Account", icon: .person)
        Bugeye.registerSection("Orders", icon: .cart)
    }

    private func saveLayout() {
        let layout = HomeLayout(
            order: ["links", "network", "section:Orders", "activity"], hidden: ["mocks", "section:Debug"])
        HomeLayoutStore(fileURL: BugeyeStorage.fileURL(HomeLayoutStore.fileName)).save(layout)
        settle()
    }

    func testEditModeWithTheDefaultLayout() {
        registerSections()
        assertScreen(
            RootView(startsEditing: true, onClose: {}), named: "editLayout", wrapped: false, styles: [.light, .dark],
            height: 1100)
    }

    func testEditModeWithHiddenBoxes() {
        registerSections()
        saveLayout()
        assertScreen(
            RootView(startsEditing: true, onClose: {}), named: "editLayoutHidden", wrapped: false,
            styles: [.light, .dark], height: 1100)
    }

    func testHomeFollowsTheSavedLayout() {
        registerSections()
        saveLayout()
        assertScreen(RootView(onClose: {}), named: "homeSavedLayout", wrapped: false, height: 1000)
    }

    func testEditModeAtTheLargestText() {
        registerSections()
        saveLayout()
        assertScreen(
            RootView(startsEditing: true, onClose: {}).environment(\.dynamicTypeSize, .accessibility5),
            named: "editLayoutLargestText", wrapped: false, height: 2400)
    }
}
