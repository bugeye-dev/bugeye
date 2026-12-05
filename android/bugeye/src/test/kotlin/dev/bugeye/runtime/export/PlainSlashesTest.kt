package dev.bugeye.runtime.export

import dev.bugeye.runtime.export.ExportFixtures.exchange
import dev.bugeye.runtime.mocking.MockRulesTransfer
import dev.bugeye.runtime.persist.SpecJson
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlainSlashesTest {

    // A "</" is the one place the JVM's org.json escapes a slash, as Android's does everywhere.
    private val url = "https://api.example.test/v1/a</b?next=/home"

    @Test
    fun aHarWritesSlashesPlainly() {
        val text = HarExporter(masked = false).text(listOf(exchange(1, url = url)))
        assertFalse(text.contains("\\/"))
        assertTrue(text.contains("\"url\": \"$url\""))
        val parsed = JSONObject(text).getJSONObject("log").getJSONArray("entries").getJSONObject(0)
        assertEquals(url, parsed.getJSONObject("request").getString("url"))
    }

    @Test
    fun exportedMockRulesWriteSlashesPlainly() {
        val rule = ExportFixtures.rules().first()
        val text = MockRulesTransfer.exportText(
            listOf(rule.copy(match = rule.match.copy(url = rule.match.url.copy(value = url)))),
            masked = false,
        )
        assertFalse(text.contains("\\/"))
        assertTrue(text.contains("\"format\":\"bugeye/mock-rules\""))
        assertTrue(text.contains("\"value\":\"$url\""))
        val value = JSONObject(text).getJSONArray("rules").getJSONObject(0).getJSONObject("match").getJSONObject("url")
        assertEquals(url, value.getString("value"))
    }

    @Test
    fun onlyEscapedSlashesLoseTheirBackslash() {
        assertEquals("a/b", SpecJson.plainSlashes("a\\/b"))
        assertEquals("a\\\\/b", SpecJson.plainSlashes("a\\\\/b"))
        assertEquals("a\\\\/b", SpecJson.plainSlashes("a\\\\\\/b"))
        assertEquals("\"q\\\"/\\n\"", SpecJson.plainSlashes("\"q\\\"\\/\\n\""))
        assertEquals("trailing\\", SpecJson.plainSlashes("trailing\\"))
    }
}
