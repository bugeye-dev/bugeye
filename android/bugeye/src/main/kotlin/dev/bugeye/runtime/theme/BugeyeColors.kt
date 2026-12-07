package dev.bugeye.runtime.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** A tinted fill with the ink that reads on it: icon tiles, callouts, stat values. */
@Immutable
internal class Tone(val fill: Color, val ink: Color)

/** A tag's fill and text; [border] is set only for the outline tag. */
@Immutable
internal class TagColors(val fill: Color, val text: Color, val border: Color? = null)

/** The one place the second action colour (selected tabs and chips, ghost buttons, eyebrows) is defined. */
@Immutable
internal class Inverse(val fill: Color, val on: Color)

@Immutable
internal class BugeyeColors(
    val night: Boolean,
    val canvas: Color,
    val surface: Color,
    val subtle: Color,
    val hero: Color,
    val border: Color,
    val borderStrong: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val onHero: Color,
    val onHeroMuted: Color,
    val inverse: Inverse,
    val success: Color,
    val successSubtle: Color,
    val successText: Color,
    val warning: Color,
    val warningSubtle: Color,
    val warningText: Color,
    val danger: Color,
    val dangerSubtle: Color,
    val dangerText: Color,
    val info: Color,
    val accent: Color,
    val onAccent: Color,
    val accentPressed: Color,
    val accentSubtle: Color,
    val accentText: Color,
    val violet: Tone,
    val blue: Tone,
    val amber: Tone,
    val green: Tone,
    val accentTone: Tone,
    val dangerTone: Tone,
    val tagYellow: TagColors,
    val tagBlue: TagColors,
    val tagPurple: TagColors,
    val tagAccent: TagColors,
    val tagNeutral: TagColors,
    val tagOutline: TagColors,
    val tagSolid: TagColors,
    val codeKey: Color,
    val codeString: Color,
    val codeNumber: Color,
    val codeLiteral: Color,
    val codePunctuation: Color,
    val searchMatch: Color,
    val searchMatchActive: Color,
    val shadowInk: Color,
) {
    /** Bugeye's own gradient for the identity card. */
    val identityGradient: Brush
        get() = if (night) {
            Brush.linearGradient(listOf(accent.copy(alpha = 0.22f).compositeOver(surface), surface))
        } else {
            Brush.linearGradient(
                0f to accent.copy(alpha = 0.18f).compositeOver(surface),
                0.55f to accentSubtle,
                1f to surface,
            )
        }

    /** Any dark hero or featured block. */
    val heroGradient: Brush get() = Brush.linearGradient(listOf(hero, lerp(hero, accent, 0.28f)))

    fun toneFor(kind: ToneKind): Tone = when (kind) {
        ToneKind.Violet -> violet
        ToneKind.Blue -> blue
        ToneKind.Amber -> amber
        ToneKind.Green -> green
        ToneKind.Accent -> accentTone
        ToneKind.Danger -> dangerTone
    }

    companion object {
        private fun c(rgb: Int) = Color(0xFF000000.toInt() or rgb)

        fun of(accent: AccentResolver.Result, night: Boolean): BugeyeColors {
            val fill = Color(accent.accent)
            val surface = if (night) c(0x1B1A23) else c(0xFFFFFF)
            val subtleAccent = fill.copy(alpha = if (night) 0.22f else 0.14f).compositeOver(surface)
            val accentText = Color(if (night) accent.accentTextDark else accent.accentTextLight)
            val ink = if (night) c(0xF4F3F8) else c(0x01073C)
            val canvas = if (night) c(0x111017) else c(0xFAF8F5)
            val danger = if (night) c(0xF2554A) else c(0xD92D20)
            val dangerFill = if (night) c(0x3F2C32) else c(0xFBEAE9)
            val dangerInk = if (night) c(0xFF8A7E) else c(0xD92D20)
            fun tone(lightFill: Int, lightInk: Int, darkFill: Int, darkInk: Int) =
                if (night) Tone(c(darkFill), c(darkInk)) else Tone(c(lightFill), c(lightInk))
            fun tag(lightFill: Int, lightText: Int, darkFill: Int, darkText: Int) =
                if (night) TagColors(c(darkFill), c(darkText)) else TagColors(c(lightFill), c(lightText))
            return BugeyeColors(
                night = night,
                canvas = canvas,
                surface = surface,
                subtle = if (night) c(0x262431) else c(0xECE7F8),
                hero = if (night) c(0x1F1C33) else c(0x01073C),
                border = if (night) c(0x2E2C3A) else c(0xE8E5F2),
                borderStrong = if (night) c(0x5A566E) else c(0xA8A4BC),
                textPrimary = ink,
                textSecondary = if (night) c(0xA8A4BC) else c(0x6E6A88),
                textTertiary = if (night) c(0x6E6A88) else c(0xA8A4BC),
                onHero = Color.White,
                onHeroMuted = Color.White.copy(alpha = 0.8f),
                inverse = Inverse(fill = ink, on = if (night) canvas else surface),
                success = c(0x5BB98B),
                successSubtle = if (night) c(0x2B3838) else c(0xDDF6EC),
                successText = if (night) c(0x7ED3A6) else c(0x1E874B),
                warning = c(0xFEBB10),
                warningSubtle = if (night) c(0x3E362C) else c(0xFDE68A),
                warningText = if (night) c(0xF6CB5C) else c(0x77302F),
                danger = danger,
                dangerSubtle = dangerFill,
                dangerText = dangerInk,
                info = c(0x6E9BE0),
                accent = fill,
                onAccent = Color(accent.onAccent),
                accentPressed = Color.Black.copy(alpha = 0.12f).compositeOver(fill),
                accentSubtle = subtleAccent,
                accentText = accentText,
                violet = tone(0xF1E5FF, 0x4101F7, 0x332F46, 0xB4A0FF),
                blue = tone(0xC3D1F9, 0x1E3A8A, 0x313445, 0xA6BEF5),
                amber = tone(0xFDE68A, 0x77302F, 0x3E362C, 0xF6CB5C),
                green = tone(0xDDF6EC, 0x1E874B, 0x2B3838, 0x7ED3A6),
                accentTone = Tone(subtleAccent, accentText),
                dangerTone = Tone(dangerFill, dangerInk),
                tagYellow = tag(0xFDE68A, 0x77302F, 0x3E362C, 0xF6CB5C),
                tagBlue = tag(0xC3D1F9, 0x1E3A8A, 0x313445, 0xA6BEF5),
                tagPurple = tag(0xEBD2F1, 0x4101F7, 0x332F46, 0xB4A0FF),
                tagAccent = TagColors(subtleAccent, accentText),
                tagNeutral = tag(0xE5E1DA, 0x01073C, 0x34323F, 0xF4F3F8),
                tagOutline = TagColors(surface, accentText, border = accentText),
                tagSolid = TagColors(accentText, surface),
                // Fixed, never the accent; each has 4.5:1 or more on `subtle`, the code well.
                codeKey = if (night) c(0xC4B5FD) else c(0x5B21B6),
                codeString = if (night) c(0xFDBA74) else c(0x9A3412),
                codeNumber = if (night) c(0x6EE7B7) else c(0x047857),
                codeLiteral = if (night) c(0x93C5FD) else c(0x1D4ED8),
                codePunctuation = if (night) c(0xA8A4BC) else c(0x676480),
                searchMatch = c(0xFEBB10).copy(alpha = 0.4f),
                searchMatchActive = c(0xFEBB10),
                shadowInk = c(0x01073C),
            )
        }
    }
}

internal enum class ToneKind { Violet, Blue, Amber, Green, Accent, Danger }

/** Page rhythm and the spacing scale from the design system. */
internal object BugeyeSpace {
    val s2: Dp = 2.dp
    val s4: Dp = 4.dp
    val s6: Dp = 6.dp
    val s8: Dp = 8.dp
    val s10: Dp = 10.dp
    val s12: Dp = 12.dp
    val s16: Dp = 16.dp
    val s20: Dp = 20.dp
    val s24: Dp = 24.dp
    val s32: Dp = 32.dp
    val s48: Dp = 48.dp
    val gutter: Dp = 16.dp
    val touch: Dp = 44.dp
    val topBar: Dp = 62.dp
}

internal object BugeyeRadius {
    val xs: Dp = 4.dp
    val sm: Dp = 8.dp
    val tile: Dp = 12.dp
    val md: Dp = 16.dp
    val panel: Dp = 20.dp
    val lg: Dp = 24.dp
    val pill: Dp = 999.dp
}
