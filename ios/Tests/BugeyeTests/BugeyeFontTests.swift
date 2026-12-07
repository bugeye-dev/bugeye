import SwiftUI
import UIKit
import XCTest

@testable import Bugeye

final class BugeyeFontTests: XCTestCase {
    func testBundledOnestRegistersOnce() {
        XCTAssertTrue(BugeyeFont.isAvailable)
        XCTAssertTrue(BugeyeFont.isAvailable)
    }

    @MainActor func testBundledJetBrainsMonoRegistersForJSON() {
        XCTAssertTrue(BugeyeFont.isCodeAvailable)
        XCTAssertEqual(JsonMetrics.at(13).uiFont.fontName, "JetBrainsMono-Regular")
        XCTAssertEqual(JsonMetrics.at(13).lineSpacing + JsonMetrics.at(13).uiFont.lineHeight, 19.5, accuracy: 0.01)
    }

    func testEveryWeightResolvesToOnest() {
        for weight in [Font.Weight.regular, .medium, .semibold, .bold] {
            let name = BugeyeFont.postScriptName(weight)
            XCTAssertEqual(UIFont(name: name, size: 12)?.fontName, name)
        }
    }
}
