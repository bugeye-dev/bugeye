package dev.bugeye.runtime.theme

import androidx.compose.ui.graphics.luminance
import java.io.File
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccentResolverTest {

    private fun vectors(): JSONArray {
        val dir = System.getProperty("bugeye.spec.dir") ?: error("bugeye.spec.dir is not set")
        return JSONArray(File(dir, "fixtures/accent/vectors.json").readText())
    }

    private fun rgb(hex: String) = hex.removePrefix("#").toInt(16)

    private fun hex(argb: Int) = "#%06X".format(argb and 0xFFFFFF)

    @Test
    fun sharedVectors() {
        val cases = vectors()
        assertTrue(cases.length() > 0)
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val input = if (case.isNull("input")) null else rgb(case.getString("input"))
            val result = when (case.getString("source")) {
                "config" -> AccentResolver.resolve(config = input, host = null)
                "host" -> AccentResolver.resolve(config = null, host = input)
                else -> AccentResolver.resolve(config = null, host = null)
            }
            val expected = case.getJSONObject("expected")
            val name = case.getString("name")
            assertEquals(name, expected.getString("accent"), hex(result.accent))
            assertEquals(name, expected.getString("onAccent"), hex(result.onAccent))
            assertEquals(name, expected.getBoolean("usedFallback"), result.usedFallback)
            assertEquals(name, expected.getString("accentTextLight"), hex(result.accentTextLight))
            assertEquals(name, expected.getString("accentTextDark"), hex(result.accentTextDark))
        }
    }

    @Test
    fun configBeatsHost() {
        val result = AccentResolver.resolve(config = 0xFFFFFF, host = 0x6200EE)
        assertEquals("#FFFFFF", hex(result.accent))
    }

    @Test
    fun resultIsOpaque() {
        assertEquals(0xFF, AccentResolver.resolve(config = 0x00123456, host = null).accent ushr 24)
    }

    @Test
    fun accentTextReadsOnAccentSubtle() {
        for (accent in listOf(0x7C3AED, 0x16A34A, 0xF97316, 0xDB2777)) {
            val result = AccentResolver.resolve(config = accent, host = null)
            for (night in listOf(false, true)) {
                val colors = BugeyeColors.of(result, night)
                val hi = maxOf(colors.accentSubtle.luminance(), colors.accentText.luminance()) + 0.05f
                val lo = minOf(colors.accentSubtle.luminance(), colors.accentText.luminance()) + 0.05f
                assertTrue("${hex(accent)} night=$night", hi / lo >= 4.5f)
            }
        }
    }
}
