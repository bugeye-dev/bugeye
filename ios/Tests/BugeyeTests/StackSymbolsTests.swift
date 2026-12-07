import XCTest
@testable import Bugeye

final class StackSymbolsTests: XCTestCase {
    func testSwiftSymbolsAreDemangledInPlace() {
        let stack = """
            3   Fernway   0x0000000102a3c4d8 $s7Fernway8ShopViewV4bodyQrvg + 128
            4   CoreFoundation   0x00000001804b1234 __exceptionPreprocess + 164
            """
        XCTAssertEqual(
            StackSymbols.demangled(stack),
            """
            3   Fernway   0x0000000102a3c4d8 Fernway.ShopView.body.getter : some + 128
            4   CoreFoundation   0x00000001804b1234 __exceptionPreprocess + 164
            """)
    }

    func testUnreadableSymbolsStayRaw() {
        XCTAssertEqual(StackSymbols.demangled("0 App 0x1 $sZZZ + 4"), "0 App 0x1 $sZZZ + 4")
        XCTAssertEqual(StackSymbols.demangled(""), "")
    }
}
