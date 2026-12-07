import SwiftUI
import UIKit
import XCTest

@testable import Bugeye

final class AccentTests: XCTestCase {
    private struct Case: Decodable {
        struct Expected: Decodable {
            let accent: String
            let onAccent: String
            let usedFallback: Bool
            let accentTextLight: String
            let accentTextDark: String
        }
        let name: String
        let source: String
        let input: String?
        let expected: Expected
    }

    private static let root = URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent().deletingLastPathComponent()
        .deletingLastPathComponent().deletingLastPathComponent()

    private func rgb(_ hex: String) -> UInt32 { UInt32(hex.dropFirst(), radix: 16)! }

    private func hex(_ value: UInt32) -> String { String(format: "#%06X", value) }

    func testSharedVectors() throws {
        let url = Self.root.appendingPathComponent("spec/fixtures/accent/vectors.json")
        guard FileManager.default.fileExists(atPath: url.path) else {
            throw XCTSkip("spec/fixtures/accent/vectors.json does not exist yet")
        }
        let cases = try JSONDecoder().decode([Case].self, from: Data(contentsOf: url))
        XCTAssertFalse(cases.isEmpty)
        for item in cases {
            let input = item.input.map(rgb)
            let result: AccentResolver.Result
            switch item.source {
            case "config": result = AccentResolver.resolve(config: input, host: nil)
            case "host": result = AccentResolver.resolve(config: nil, host: input)
            default: result = AccentResolver.resolve(config: nil, host: nil)
            }
            XCTAssertEqual(hex(result.accent), item.expected.accent, item.name)
            XCTAssertEqual(hex(result.onAccent), item.expected.onAccent, item.name)
            XCTAssertEqual(result.usedFallback, item.expected.usedFallback, item.name)
            XCTAssertEqual(hex(result.accentTextLight), item.expected.accentTextLight, item.name)
            XCTAssertEqual(hex(result.accentTextDark), item.expected.accentTextDark, item.name)
        }
    }

    func testAccentTextReadsOnAccentSubtle() {
        func lum(_ c: UInt32) -> Double {
            func lin(_ v: UInt32) -> Double {
                let x = Double(v) / 255
                return x <= 0.04045 ? x / 12.92 : pow((x + 0.055) / 1.055, 2.4)
            }
            return 0.2126 * lin((c >> 16) & 255) + 0.7152 * lin((c >> 8) & 255) + 0.0722 * lin(c & 255)
        }
        for accent: UInt32 in [0x7C3AED, 0x16A34A, 0xF97316, 0xDB2777] {
            let result = AccentResolver.resolve(config: accent, host: nil)
            let cases = [
                (result.accentTextLight, AccentResolver.over(result.accent, 0xFFFFFF, alpha: 0.14)),
                (result.accentTextDark, AccentResolver.over(result.accent, 0x1B1A23, alpha: 0.22))
            ]
            for (text, fill) in cases {
                let hi = max(lum(text), lum(fill)) + 0.05
                let lo = min(lum(text), lum(fill)) + 0.05
                XCTAssertGreaterThanOrEqual(hi / lo, 4.5, hex(accent))
            }
        }
    }

    func testConfigBeatsHost() {
        XCTAssertEqual(hex(AccentResolver.resolve(config: 0xFFFFFF, host: 0x6200EE).accent), "#FFFFFF")
    }

    // MARK: Host colour

    private func host(name: String?, colors: [String: UIColor] = [:]) -> HostAccent {
        HostAccent(accentColorName: { name }, namedColor: { colors[$0] })
    }

    func testReadsTheNamedAccentColor() {
        let source = host(
            name: "AccentColor", colors: ["AccentColor": UIColor(red: 0.545, green: 0.361, blue: 0.965, alpha: 1)])
        XCTAssertEqual(source.read(windowTint: nil).map(hex), "#8B5CF6")
    }

    func testDarkVariantIsUsed() {
        let dynamic = UIColor { $0.userInterfaceStyle == .dark ? UIColor(red: 1, green: 0, blue: 0, alpha: 1) : .black }
        XCTAssertEqual(host(name: "A", colors: ["A": dynamic]).read(windowTint: nil).map(hex), "#FF0000")
    }

    func testNoPlistKeyAndNoTintIsUnset() {
        XCTAssertNil(host(name: nil).read(windowTint: nil))
    }

    func testNamedColorThatDoesNotExistFallsToTint() {
        let source = host(name: "AccentColor")
        XCTAssertEqual(source.read(windowTint: UIColor(red: 0, green: 0.5, blue: 0.5, alpha: 1)).map(hex), "#008080")
    }

    func testSystemTintDoesNotCount() {
        XCTAssertNil(host(name: nil).read(windowTint: .systemBlue))
        XCTAssertNil(host(name: nil).read(windowTint: UIWindow().tintColor))
    }

    func testChangedWindowTintCounts() {
        let window = UIWindow()
        window.tintColor = UIColor(red: 0.9, green: 0.2, blue: 0.6, alpha: 1)
        XCTAssertNotNil(host(name: nil).read(windowTint: window.tintColor))
    }

    func testThemeFollowsTheHostThenConfig() {
        BugeyeHub.resetForTesting()
        defer { BugeyeHub.resetForTesting() }
        let violet = host(name: "A", colors: ["A": UIColor(red: 0.545, green: 0.361, blue: 0.965, alpha: 1)])
        BugeyeTheme.refreshAccent(keyWindow: nil, hostAccent: violet)
        XCTAssertEqual(
            UIColor(BugeyeTheme.accent).cgColor.components?.prefix(3).map { Int(($0 * 255).rounded()) }, [152, 113, 255]
        )
        var config = BugeyeConfig()
        config.accent = Color(red: 1, green: 1, blue: 1)
        BugeyeHub.config = config
        BugeyeTheme.refreshAccent(keyWindow: nil, hostAccent: violet)
        XCTAssertEqual(
            UIColor(BugeyeTheme.accent).cgColor.components?.prefix(3).map { Int(($0 * 255).rounded()) }, [255, 255, 255]
        )
        BugeyeHub.config = BugeyeConfig()
        BugeyeTheme.refreshAccent(keyWindow: nil, hostAccent: host(name: nil))
        XCTAssertEqual(
            UIColor(BugeyeTheme.accent).cgColor.components?.prefix(3).map { Int(($0 * 255).rounded()) }, [34, 211, 238])
    }
}
