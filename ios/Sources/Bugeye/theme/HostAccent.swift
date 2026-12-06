import SwiftUI
import UIKit

/// The host app's own accent: its asset catalog accent colour, else the key window's tint.
struct HostAccent {
    var accentColorName: () -> String?
    var namedColor: (String) -> UIColor?

    static let live = HostAccent(
        accentColorName: { Bundle.main.object(forInfoDictionaryKey: "NSAccentColorName") as? String },
        namedColor: { UIColor(named: $0, in: .main, compatibleWith: darkTraits) }
    )

    static let darkTraits = UITraitCollection(userInterfaceStyle: .dark)

    /// 0xRRGGBB, or nil when the app sets none. `windowTint` is the key window's `tintColor`.
    func read(windowTint: UIColor?) -> UInt32? {
        if let name = accentColorName(), let color = namedColor(name), let rgb = Self.rgb(of: color) {
            return rgb
        }
        if let tint = windowTint, !Self.isSystemTint(tint) { return Self.rgb(of: tint) }
        return nil
    }

    /// An asset with no colour set has no `NSAccentColorName`, and `UIColor(named:)` finds nothing.
    static func rgb(of color: UIColor, traits: UITraitCollection = darkTraits) -> UInt32? {
        let resolved = color.resolvedColor(with: traits)
        guard let space = CGColorSpace(name: CGColorSpace.sRGB),
            let converted = resolved.cgColor.converted(to: space, intent: .defaultIntent, options: nil),
            let c = converted.components, c.count >= 3
        else { return nil }
        let byte = { (x: CGFloat) in UInt32((min(1, max(0, x)) * 255).rounded()) }
        return (byte(c[0]) << 16) | (byte(c[1]) << 8) | byte(c[2])
    }

    /// A window tint nobody changed is the system blue, which would make every host look blue.
    static func isSystemTint(_ tint: UIColor) -> Bool {
        guard let value = rgb(of: tint) else { return true }
        let lightTraits = UITraitCollection(userInterfaceStyle: .light)
        return [darkTraits, lightTraits].contains { traits in
            guard let reference = rgb(of: .systemBlue, traits: traits) else { return false }
            return [16, 8, 0].allSatisfy { abs(Int((value >> $0) & 0xFF) - Int((reference >> $0) & 0xFF)) <= 2 }
        }
    }
}
