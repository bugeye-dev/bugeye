package dev.bugeye.runtime.theme

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** The Accent convention from spec/README.md: config, then the host app's colour, then cyan. */
internal object AccentResolver {

    class Result(
        val accent: Int,
        val onAccent: Int,
        val usedFallback: Boolean,
        val accentTextLight: Int,
        val accentTextDark: Int,
    )

    private const val CYAN = 0x22D3EE
    private const val SURFACE_RAISED = 0x23232E
    private const val LIGHT_SURFACE = 0xFFFFFF
    private const val DARK_SURFACE = 0x1B1A23
    private val LIGHT_BACKGROUNDS = intArrayOf(0xFAF8F5, 0xFFFFFF, 0xECE7F8, 0xF1E5FF, 0xFDE68A, 0xDDF6EC, 0xFBEAE9)
    private val DARK_BACKGROUNDS = intArrayOf(0x111017, 0x1B1A23, 0x262431, 0x1F1C33)
    private const val MIN_CONTRAST = 4.5
    private const val MIN_CHROMA = 0.04
    private const val HUE_CLASH = 22.0
    private const val LIFT_STEP = 0.01
    private val STATUS_HUES = intArrayOf(0x6BD98D, 0xE8C468, 0xE87A7A).map { hslHue(it) }

    /** [config] is the developer's colour, [host] the host app's; either may be null. Alpha is ignored. */
    fun resolve(config: Int?, host: Int?): Result = when {
        config != null -> finish(config and 0xFFFFFF, false)

        host != null && !isGrey(host and 0xFFFFFF) && !clashesWithStatus(host and 0xFFFFFF) ->
            finish(host and 0xFFFFFF, false)

        else -> finish(CYAN, true)
    }

    private fun finish(rgb: Int, usedFallback: Boolean): Result {
        val lifted = lift(rgb)
        return Result(
            accent = opaque(lifted),
            onAccent = opaque(onAccent(lifted)),
            usedFallback = usedFallback,
            accentTextLight = opaque(accentText(lifted, dark = false)),
            accentTextDark = opaque(accentText(lifted, dark = true)),
        )
    }

    private fun opaque(rgb: Int) = 0xFF000000.toInt() or rgb

    private fun over(color: Int, base: Int, alpha: Double): Int {
        fun mix(shift: Int) = (channel(color, shift) * alpha + channel(base, shift) * (1 - alpha)).roundToInt()
        return (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }

    /** Darkens (light) or lifts (dark) in OKLCH until the accent reads at 4.5:1 on every background it sits on. */
    private fun accentText(rgb: Int, dark: Boolean): Int {
        val backs = if (dark) {
            DARK_BACKGROUNDS.toList() + over(rgb, DARK_SURFACE, 0.16)
        } else {
            LIGHT_BACKGROUNDS.toList() + over(rgb, LIGHT_SURFACE, 0.12)
        }
        fun ok(c: Int) = backs.all { contrast(c, it) >= MIN_CONTRAST }
        if (ok(rgb)) return rgb
        val (l, c, h) = toOklch(rgb)
        val sign = if (dark) 1 else -1
        var steps = 0
        while (true) {
            steps++
            val target = l + sign * LIFT_STEP * steps
            val candidate = fromOklch(target.coerceIn(0.0, 1.0), c, h)
            if (ok(candidate) || target >= 1.0 || target <= 0.0) return candidate
        }
    }

    private fun onAccent(rgb: Int): Int = if (contrast(rgb, 0x000000) >= contrast(rgb, 0xFFFFFF)) 0x000000 else 0xFFFFFF

    private fun lift(rgb: Int): Int {
        if (contrast(rgb, SURFACE_RAISED) >= MIN_CONTRAST) return rgb
        val (l, c, h) = toOklch(rgb)
        var steps = 0
        while (true) {
            steps++
            val target = l + LIFT_STEP * steps
            val candidate = fromOklch(min(1.0, target), c, h)
            if (contrast(candidate, SURFACE_RAISED) >= MIN_CONTRAST || target >= 1.0) return candidate
        }
    }

    private fun isGrey(rgb: Int) = toOklch(rgb).second < MIN_CHROMA

    private fun clashesWithStatus(rgb: Int): Boolean {
        val hue = hslHue(rgb)
        return STATUS_HUES.any {
            val d = abs(hue - it) % 360
            min(d, 360 - d) <= HUE_CLASH
        }
    }

    private fun channel(rgb: Int, shift: Int) = (rgb shr shift) and 0xFF

    private fun linear(c: Int): Double {
        val x = c / 255.0
        return if (x <= 0.04045) x / 12.92 else ((x + 0.055) / 1.055).pow(2.4)
    }

    private fun gamma(x: Double) = if (x <= 0.0031308) 12.92 * x else 1.055 * x.pow(1 / 2.4) - 0.055

    private fun luminance(rgb: Int) =
        0.2126 * linear(channel(rgb, 16)) + 0.7152 * linear(channel(rgb, 8)) + 0.0722 * linear(channel(rgb, 0))

    private fun contrast(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    private fun toOklch(rgb: Int): Triple<Double, Double, Double> {
        val r = linear(channel(rgb, 16))
        val g = linear(channel(rgb, 8))
        val b = linear(channel(rgb, 0))
        val l = Math.cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = Math.cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = Math.cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        val lightness = 0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s
        val a = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
        val bb = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
        val hue = Math.toDegrees(atan2(bb, a)).let { if (it < 0) it + 360 else it }
        return Triple(lightness, hypot(a, bb), hue)
    }

    private fun linearRgb(l: Double, c: Double, h: Double): DoubleArray {
        val a = c * cos(Math.toRadians(h))
        val b = c * sin(Math.toRadians(h))
        val lp = (l + 0.3963377774 * a + 0.2158037573 * b).pow(3)
        val mp = (l - 0.1055613458 * a - 0.0638541728 * b).pow(3)
        val sp = (l - 0.0894841775 * a - 1.2914855480 * b).pow(3)
        return doubleArrayOf(
            4.0767416621 * lp - 3.3077115913 * mp + 0.2309699292 * sp,
            -1.2684380046 * lp + 2.6097574011 * mp - 0.3413193965 * sp,
            -0.0041960863 * lp - 0.7034186147 * mp + 1.7076147010 * sp,
        )
    }

    private fun inGamut(rgb: DoubleArray) = rgb.all { it >= -1e-6 && it <= 1 + 1e-6 }

    /** Out of gamut, chroma is reduced just enough to fit. */
    private fun fromOklch(l: Double, chroma: Double, h: Double): Int {
        var c = chroma
        if (!inGamut(linearRgb(l, c, h))) {
            var lo = 0.0
            var hi = c
            repeat(30) {
                val mid = (lo + hi) / 2
                if (inGamut(linearRgb(l, mid, h))) lo = mid else hi = mid
            }
            c = lo
        }
        val out = linearRgb(l, c, h).map { (gamma(it.coerceIn(0.0, 1.0)) * 255).roundToInt().coerceIn(0, 255) }
        return (out[0] shl 16) or (out[1] shl 8) or out[2]
    }

    private fun hslHue(rgb: Int): Double {
        val r = channel(rgb, 16) / 255.0
        val g = channel(rgb, 8) / 255.0
        val b = channel(rgb, 0) / 255.0
        val mx = max(r, max(g, b))
        val d = mx - min(r, min(g, b))
        if (d == 0.0) return 0.0
        val h = when (mx) {
            r -> ((g - b) / d).mod(6.0)
            g -> (b - r) / d + 2
            else -> (r - g) / d + 4
        }
        return h * 60.0
    }
}
