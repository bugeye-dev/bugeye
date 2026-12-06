import Foundation

/// The Accent convention from spec/README.md: config, then the host app's colour, then cyan.
enum AccentResolver {
    struct Result: Equatable {
        let accent: UInt32
        let onAccent: UInt32
        let usedFallback: Bool
        let accentTextLight: UInt32
        let accentTextDark: UInt32
    }

    private static let cyan: UInt32 = 0x22D3EE
    private static let surfaceRaised: UInt32 = 0x23232E
    private static let lightSurface: UInt32 = 0xFFFFFF
    private static let darkSurface: UInt32 = 0x1B1A23
    private static let lightBackgrounds: [UInt32] = [
        0xFAF8F5, 0xFFFFFF, 0xECE7F8, 0xF1E5FF, 0xFDE68A, 0xDDF6EC, 0xFBEAE9
    ]
    private static let darkBackgrounds: [UInt32] = [0x111017, 0x1B1A23, 0x262431, 0x1F1C33]
    private static let minContrast = 4.5
    private static let minChroma = 0.04
    private static let hueClash = 22.0
    private static let liftStep = 0.01
    private static let statusHues = [0x6BD98D, 0xE8C468, 0xE87A7A].map { hslHue(UInt32($0)) }

    /// `config` is the developer's colour, `host` the host app's; either may be nil. Colours are 0xRRGGBB.
    static func resolve(config: UInt32?, host: UInt32?) -> Result {
        if let config { return finish(config & 0xFFFFFF, usedFallback: false) }
        if let host, !isGrey(host & 0xFFFFFF), !clashesWithStatus(host & 0xFFFFFF) {
            return finish(host & 0xFFFFFF, usedFallback: false)
        }
        return finish(cyan, usedFallback: true)
    }

    private static func finish(_ rgb: UInt32, usedFallback: Bool) -> Result {
        let lifted = lift(rgb)
        return Result(
            accent: lifted, onAccent: onAccent(lifted), usedFallback: usedFallback,
            accentTextLight: accentText(lifted, dark: false), accentTextDark: accentText(lifted, dark: true))
    }

    private static func over(_ color: UInt32, _ base: UInt32, alpha: Double) -> UInt32 {
        func mix(_ shift: UInt32) -> UInt32 {
            UInt32((Double(channel(color, shift)) * alpha + Double(channel(base, shift)) * (1 - alpha)).rounded())
        }
        return (mix(16) << 16) | (mix(8) << 8) | mix(0)
    }

    /// Darkens (light) or lifts (dark) in OKLCH until the accent reads at 4.5:1 on every background it sits on.
    private static func accentText(_ rgb: UInt32, dark: Bool) -> UInt32 {
        let backs =
            dark
            ? darkBackgrounds + [over(rgb, darkSurface, alpha: 0.16)]
            : lightBackgrounds + [over(rgb, lightSurface, alpha: 0.12)]
        func passes(_ color: UInt32) -> Bool { backs.allSatisfy { contrast(color, $0) >= minContrast } }
        if passes(rgb) { return rgb }
        let (l, c, h) = toOklch(rgb)
        let sign = dark ? 1.0 : -1.0
        var steps = 0.0
        while true {
            steps += 1
            let target = l + sign * liftStep * steps
            let candidate = fromOklch(min(1, max(0, target)), c, h)
            if passes(candidate) || target >= 1 || target <= 0 { return candidate }
        }
    }

    private static func onAccent(_ rgb: UInt32) -> UInt32 {
        contrast(rgb, 0x000000) >= contrast(rgb, 0xFFFFFF) ? 0x000000 : 0xFFFFFF
    }

    private static func lift(_ rgb: UInt32) -> UInt32 {
        if contrast(rgb, surfaceRaised) >= minContrast { return rgb }
        let (l, c, h) = toOklch(rgb)
        var steps = 0.0
        while true {
            steps += 1
            let target = l + liftStep * steps
            let candidate = fromOklch(min(1, target), c, h)
            if contrast(candidate, surfaceRaised) >= minContrast || target >= 1 { return candidate }
        }
    }

    private static func isGrey(_ rgb: UInt32) -> Bool { toOklch(rgb).1 < minChroma }

    private static func clashesWithStatus(_ rgb: UInt32) -> Bool {
        let hue = hslHue(rgb)
        return statusHues.contains {
            let d = abs(hue - $0).truncatingRemainder(dividingBy: 360)
            return min(d, 360 - d) <= hueClash
        }
    }

    private static func channel(_ rgb: UInt32, _ shift: UInt32) -> Int { Int((rgb >> shift) & 0xFF) }

    private static func linear(_ c: Int) -> Double {
        let x = Double(c) / 255
        return x <= 0.04045 ? x / 12.92 : pow((x + 0.055) / 1.055, 2.4)
    }

    private static func gamma(_ x: Double) -> Double {
        x <= 0.0031308 ? 12.92 * x : 1.055 * pow(x, 1 / 2.4) - 0.055
    }

    private static func luminance(_ rgb: UInt32) -> Double {
        0.2126 * linear(channel(rgb, 16)) + 0.7152 * linear(channel(rgb, 8)) + 0.0722 * linear(channel(rgb, 0))
    }

    private static func contrast(_ a: UInt32, _ b: UInt32) -> Double {
        let la = luminance(a)
        let lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    private static func toOklch(_ rgb: UInt32) -> (Double, Double, Double) {
        let r = linear(channel(rgb, 16))
        let g = linear(channel(rgb, 8))
        let b = linear(channel(rgb, 0))
        let l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        let m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        let s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        let lightness = 0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s
        let a = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
        let bb = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
        var hue = atan2(bb, a) * 180 / .pi
        if hue < 0 { hue += 360 }
        return (lightness, hypot(a, bb), hue)
    }

    private static func linearRgb(_ l: Double, _ c: Double, _ h: Double) -> [Double] {
        let a = c * cos(h * .pi / 180)
        let b = c * sin(h * .pi / 180)
        let lp = pow(l + 0.3963377774 * a + 0.2158037573 * b, 3)
        let mp = pow(l - 0.1055613458 * a - 0.0638541728 * b, 3)
        let sp = pow(l - 0.0894841775 * a - 1.2914855480 * b, 3)
        return [
            4.0767416621 * lp - 3.3077115913 * mp + 0.2309699292 * sp,
            -1.2684380046 * lp + 2.6097574011 * mp - 0.3413193965 * sp,
            -0.0041960863 * lp - 0.7034186147 * mp + 1.7076147010 * sp
        ]
    }

    private static func inGamut(_ rgb: [Double]) -> Bool { rgb.allSatisfy { $0 >= -1e-6 && $0 <= 1 + 1e-6 } }

    /// Out of gamut, chroma is reduced just enough to fit.
    private static func fromOklch(_ l: Double, _ chroma: Double, _ h: Double) -> UInt32 {
        var c = chroma
        if !inGamut(linearRgb(l, c, h)) {
            var lo = 0.0
            var hi = c
            for _ in 0..<30 {
                let mid = (lo + hi) / 2
                if inGamut(linearRgb(l, mid, h)) { lo = mid } else { hi = mid }
            }
            c = lo
        }
        let out = linearRgb(l, c, h).map { UInt32(min(255, max(0, (gamma(min(1, max(0, $0))) * 255).rounded()))) }
        return (out[0] << 16) | (out[1] << 8) | out[2]
    }

    private static func hslHue(_ rgb: UInt32) -> Double {
        let r = Double(channel(rgb, 16)) / 255
        let g = Double(channel(rgb, 8)) / 255
        let b = Double(channel(rgb, 0)) / 255
        let mx = max(r, g, b)
        let d = mx - min(r, g, b)
        if d == 0 { return 0 }
        let h: Double
        if mx == r {
            let x = ((g - b) / d).truncatingRemainder(dividingBy: 6)
            h = x < 0 ? x + 6 : x
        } else if mx == g {
            h = (b - r) / d + 2
        } else {
            h = (r - g) / d + 4
        }
        return h * 60
    }
}
