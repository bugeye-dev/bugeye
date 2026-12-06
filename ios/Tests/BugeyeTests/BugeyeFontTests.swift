import SwiftUI
import UIKit
import XCTest

@testable import Bugeye

final class BugeyeFontTests: XCTestCase {
    func testBundledOnestRegistersOnce() {
        XCTAssertTrue(BugeyeFont.isAvailable)
        XCTAssertTrue(BugeyeFont.isAvailable)
    }

    func testEveryWeightResolvesToOnest() {
        for weight in [Font.Weight.regular, .medium, .semibold, .bold] {
            let name = BugeyeFont.postScriptName(weight)
            XCTAssertEqual(UIFont(name: name, size: 12)?.fontName, name)
        }
    }
}
