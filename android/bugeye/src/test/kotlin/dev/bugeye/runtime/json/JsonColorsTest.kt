package dev.bugeye.runtime.json

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import dev.bugeye.runtime.theme.AccentResolver
import dev.bugeye.runtime.theme.BugeyeColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonColorsTest {

    private fun colors(night: Boolean, host: Int? = null) =
        BugeyeColors.of(AccentResolver.resolve(config = null, host = host), night)

    private fun contrast(a: Color, b: Color): Double {
        val (hi, lo) = listOf(a.luminance().toDouble(), b.luminance().toDouble()).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    private fun tokens(colors: BugeyeColors) = mapOf(
        "key" to colors.codeKey,
        "string" to colors.codeString,
        "number" to colors.codeNumber,
        "literal" to colors.codeLiteral,
        "punctuation" to colors.codePunctuation,
    )

    @Test
    fun everyTokenReadsOnTheWellInBothThemes() {
        for (night in listOf(false, true)) {
            val colors = colors(night)
            tokens(colors).forEach { (name, color) ->
                val ratio = contrast(color, colors.subtle)
                assertTrue("$name ${if (night) "dark" else "light"} is %.2f:1".format(ratio), ratio >= 4.5)
            }
        }
    }

    @Test
    fun tokensAreTheSpecValuesAndNeverTheAccent() {
        val light = tokens(colors(night = false, host = 0x00FF0000)).mapValues { it.value.toArgbHex() }
        val dark = tokens(colors(night = true, host = 0x00FF0000)).mapValues { it.value.toArgbHex() }
        assertEquals(
            mapOf(
                "key" to "5B21B6",
                "string" to "9A3412",
                "number" to "047857",
                "literal" to "1D4ED8",
                "punctuation" to "676480",
            ),
            light,
        )
        assertEquals(
            mapOf(
                "key" to "C4B5FD",
                "string" to "FDBA74",
                "number" to "6EE7B7",
                "literal" to "93C5FD",
                "punctuation" to "A8A4BC",
            ),
            dark,
        )
    }

    private fun Color.toArgbHex(): String = "%06X".format(
        ((red * 255 + 0.5f).toInt() shl 16) or ((green * 255 + 0.5f).toInt() shl 8) or (blue * 255 + 0.5f).toInt(),
    )
}
