import XCTest

@testable import Bugeye

final class DeviceNamesTests: XCTestCase {
    func testKnownModelsReadAsTheirMarketingNames() {
        XCTAssertEqual(DeviceNames.name(for: "iPhone18,2"), "iPhone 17 Pro Max")
        XCTAssertEqual(DeviceNames.name(for: "iPhone18,4"), "iPhone Air")
        XCTAssertEqual(DeviceNames.name(for: "iPhone12,1"), "iPhone 11")
        XCTAssertEqual(DeviceNames.name(for: "iPhone17,5"), "iPhone 16e")
        XCTAssertEqual(DeviceNames.name(for: "iPad16,4"), "iPad Pro 11-inch (M4)")
    }

    func testUnknownModelsKeepTheirIdentifier() {
        XCTAssertEqual(DeviceNames.name(for: "iPhone99,1"), "iPhone99,1")
        XCTAssertEqual(DeviceNames.name(for: "arm64"), "arm64")
        XCTAssertEqual(DeviceNames.name(for: ""), "")
    }
}
