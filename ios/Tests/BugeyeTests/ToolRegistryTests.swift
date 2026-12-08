import SwiftUI
import UIKit
import XCTest

@testable import Bugeye

final class ToolRegistryTests: XCTestCase {
    private let registry = ToolRegistry()

    override func tearDown() {
        BugeyeHub.resetForTesting()
        ToolRegistry.shared.removeAll()
        super.tearDown()
    }

    private func info(_ id: String, section: String? = "App", title: String? = nil) -> ToolItem {
        ToolItem(id: id, title: title ?? id, section: section, kind: .info(secret: false, value: { id }))
    }

    private func sectionTitles() -> [String] { registry.sections.map(\.title) }

    func testIdsFollowTheSpecPattern() {
        let valid = ["a", "0", "user-id", "a.b_c-d", "env2", String(repeating: "a", count: 64)]
        let invalid = [
            "", "User", "user id", "-a", "_a", ".a", "é", "a/b", "a:b", String(repeating: "a", count: 65), "ab\n"
        ]
        for id in valid { XCTAssertTrue(ToolRegistry.isValidId(id), id) }
        for id in invalid { XCTAssertFalse(ToolRegistry.isValidId(id), id) }
    }

    func testAnInvalidIdIsIgnored() {
        XCTAssertFalse(registry.register(info("User ID")))
        XCTAssertTrue(registry.items.isEmpty)
        XCTAssertTrue(registry.sections.isEmpty)
    }

    func testRegisteringAnIdAgainReplacesItInPlace() {
        registry.register(info("a"))
        registry.register(info("b"))
        registry.register(info("c"))
        registry.register(info("b", title: "Bee"))
        XCTAssertEqual(registry.items.map(\.id), ["a", "b", "c"])
        XCTAssertEqual(registry.items[1].title, "Bee")
    }

    func testIdsAreUniqueAcrossKinds() {
        registry.register(info("cart"))
        registry.register(
            ToolItem(
                id: "cart", title: "Cart", section: nil,
                kind: .sessionData(contentType: "application/json", data: { "{}" })))
        XCTAssertEqual(registry.all.count, 1)
        guard case .sessionData = registry.all[0].kind else { return XCTFail("not replaced") }
    }

    func testUnregisterRemovesAndAnUnknownIdDoesNothing() {
        registry.register(info("a"))
        registry.register(info("b"))
        registry.unregister("a")
        registry.unregister("nope")
        XCTAssertEqual(registry.items.map(\.id), ["b"])
    }

    func testSectionsKeepTheOrderOfTheirFirstRegistration() {
        registry.register(info("a", section: "Account"))
        registry.register(info("b", section: "Debug"))
        registry.register(info("c", section: "Account"))
        registry.register(info("d"))
        XCTAssertEqual(sectionTitles(), ["Account", "Debug", "App"])
        XCTAssertEqual(registry.sections[0].items.map(\.id), ["a", "c"])

        // Account stays first while it has an item left.
        registry.unregister("a")
        XCTAssertEqual(sectionTitles(), ["Account", "Debug", "App"])
        registry.unregister("c")
        XCTAssertEqual(sectionTitles(), ["Debug", "App"])
        registry.register(info("a", section: "Account"))
        XCTAssertEqual(sectionTitles(), ["Debug", "App", "Account"])
    }

    func testMovingAnItemToAnotherSectionKeepsItsPlace() {
        registry.register(info("a", section: "One"))
        registry.register(info("b", section: "Two"))
        registry.register(info("a", section: "Three"))
        XCTAssertEqual(sectionTitles(), ["Two", "Three"])
        XCTAssertEqual(registry.items.map(\.id), ["a", "b"])
    }

    func testABlankSectionIsApp() {
        registry.register(info("a", section: "  "))
        XCTAssertEqual(registry.items[0].section, "App")
    }

    func testCallActionsAndSessionDataHaveNoSection() {
        registry.register(
            ToolItem(
                id: "cart", title: "Cart", section: nil,
                kind: .sessionData(contentType: "application/json", data: { nil })))
        XCTAssertEqual(registry.all.count, 1)
        XCTAssertTrue(registry.sections.isEmpty)
    }

    func testAFieldWithABadOrRepeatedKeyIsDroppedAndTheFormStays() {
        let fields: [FormField] = [
            .text("a", label: "A"), .text("Order ID", label: "Order"), .toggle("a", label: "Also A"),
            .toggle("b", label: "B")
        ]
        XCTAssertTrue(
            registry.register(
                ToolItem(
                    id: "f", title: "F", section: "App",
                    kind: .form(ToolForm(fields: fields, submitLabel: "Submit", submit: { _ in .success() })))))
        guard case .form(let form) = registry.items.first?.kind else { return XCTFail("no form") }
        XCTAssertEqual(form.fields.map(\.key), ["a", "b"])
        XCTAssertEqual(form.fields.first?.label, "A")
    }

    func testRegistersFromAnyThread() {
        let done = expectation(description: "registered")
        DispatchQueue.global().async {
            self.registry.register(self.info("bg"))
            done.fulfill()
        }
        wait(for: [done], timeout: 5)
        XCTAssertEqual(registry.all.map(\.id), ["bg"])
        drainMain()
        XCTAssertEqual(registry.items.map(\.id), ["bg"])
    }

    func testThePublicCallsRegisterAndUnregister() {
        Bugeye.registerInfo("user-id", title: "User ID", section: "Account") { "u_1" }
        Bugeye.registerAction("logout", title: "Log out", section: "Account", confirm: "Log out?") { nil }
        Bugeye.registerChoice("env", title: "Environment", options: ["Prod", "Staging"], current: { "Prod" }) { _ in }
        Bugeye.registerForm("f", title: "Form", fields: [.text("a", label: "A")]) { _ in .success() }
        Bugeye.registerCallAction("c", title: "Call", form: "f", matches: { _ in true }) { _ in [:] }
        Bugeye.registerSessionData("cart", title: "Cart") { "{}" }
        Bugeye.registerScreen("palette", title: "Palette", section: "Design") { _ in Text("Palette") }
        let shared = ToolRegistry.shared
        XCTAssertEqual(shared.all.map(\.id), ["user-id", "logout", "env", "f", "c", "cart", "palette"])
        XCTAssertEqual(shared.sections.map(\.title), ["Account", "App", "Design"])
        Bugeye.unregisterTool("env")
        XCTAssertNil(shared.item("env"))
    }

    func testNothingRegistersInAnAppStoreBuild() {
        BugeyeHub.environmentProvider = {
            BuildEnvironment(isSimulator: false, hasEmbeddedProvisioningProfile: false, receiptFileName: "receipt")
        }
        Bugeye.registerInfo("user-id", title: "User ID") { "u_1" }
        Bugeye.registerSessionData("cart", title: "Cart") { "{}" }
        Bugeye.registerScreen("palette", title: "Palette") { _ in Text("Palette") }
        XCTAssertTrue(ToolRegistry.shared.all.isEmpty)
    }

    func testOnlyASectionThatIsOneScreenOpensItDirectly() {
        func screen(_ id: String, section: String) -> ToolItem {
            ToolItem(id: id, title: id, section: section, kind: .screen { _ in AnyView(Text(id)) })
        }
        registry.register(screen("palette", section: "Design"))
        registry.register(screen("type", section: "Type"))
        registry.register(screen("icons", section: "Type"))
        registry.register(screen("grid", section: "Mixed"))
        registry.register(info("user-id", section: "Mixed"))
        registry.register(info("env", section: "Lone"))
        XCTAssertEqual(registry.sections.map { $0.soleScreen?.id }, ["palette", nil, nil, nil])
    }

    func testAnIconSetBeforeTheItemsShowsOnceTheyExist() {
        registry.setIcon(.person, for: "Account")
        XCTAssertTrue(registry.sections.isEmpty)
        registry.register(info("a", section: "Account"))
        XCTAssertEqual(registry.sections.first?.icon, .person)
    }

    func testAnIconSetAfterTheItemsShowsAtOnce() {
        registry.register(info("a", section: "Account"))
        XCTAssertNil(registry.sections.first?.icon)
        registry.setIcon(.lock, for: "Account")
        XCTAssertEqual(registry.sections.first?.icon, .lock)
    }

    func testSettingAnIconAgainReplacesIt() {
        registry.register(info("a", section: "Account"))
        registry.setIcon(.lock, for: "Account")
        registry.setIcon(.bell, for: "Account")
        XCTAssertEqual(registry.sections.first?.icon, .bell)
    }

    func testANilIconClearsIt() {
        registry.register(info("a", section: "Account"))
        registry.setIcon(.lock, for: "Account")
        registry.setIcon(nil, for: "Account")
        XCTAssertNil(registry.sections.first?.icon)
    }

    func testABlankTitleIsIgnored() {
        registry.register(info("a", section: "App"))
        registry.setIcon(.lock, for: "  ")
        registry.setIcon(.lock, for: "")
        XCTAssertEqual(sectionTitles(), ["App"])
        XCTAssertNil(registry.sections.first?.icon)
    }

    func testTheTitleMatchesExactly() {
        registry.register(info("a", section: "Account"))
        registry.setIcon(.lock, for: "Account ")
        registry.setIcon(.lock, for: "account")
        XCTAssertNil(registry.sections.first?.icon)
    }

    func testTheLetterIsTheTitlesFirstCharacterUppercased() {
        XCTAssertEqual(YourToolsGroup.letter(of: "account"), "A")
        XCTAssertEqual(YourToolsGroup.letter(of: "  orders"), "O")
        XCTAssertEqual(YourToolsGroup.letter(of: "🚀 Launch"), "🚀")
    }

    func testAnIconWithoutItemsShowsNothing() {
        registry.setIcon(.star, for: "Ghost")
        XCTAssertTrue(registry.sections.isEmpty)
        XCTAssertTrue(registry.items.isEmpty)
    }

    func testAnIconStaysWithItsSectionWhenItsOrderChanges() {
        registry.register(info("a", section: "One"))
        registry.register(info("b", section: "Two"))
        registry.setIcon(.cloud, for: "Two")
        registry.unregister("a")
        XCTAssertEqual(registry.sections.map(\.icon), [.cloud])
    }

    func testRegisterSectionReachesTheSharedRegistry() {
        BugeyeHub.resetForTesting()
        Bugeye.registerInfo("a", title: "A", section: "Account") { nil }
        Bugeye.registerSection("Account", icon: .person)
        let shared = ToolRegistry.shared
        XCTAssertEqual(shared.sections.first?.icon, .person)
    }

    func testEveryIconHasAnSFSymbolOnThisSystem() {
        for icon in BugeyeIcon.allCases {
            XCTAssertNotNil(UIImage(systemName: icon.symbol), "\(icon) -> \(icon.symbol)")
        }
    }
}
