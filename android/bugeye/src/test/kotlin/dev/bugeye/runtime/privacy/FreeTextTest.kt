package dev.bugeye.runtime.privacy

import dev.bugeye.runtime.persist.specDirectory
import java.io.File
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FreeTextTest {

    @Test
    fun sharedVectors() {
        val cases = JSONArray(File(specDirectory(), "fixtures/redaction/free-text.json").readText())
        assertTrue(cases.length() > 0)
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            assertEquals(case.getString("input"), case.getString("expected"), FreeText.mask(case.getString("input")))
        }
    }

    @Test
    fun maskingTwiceChangesNothing() {
        val cases = JSONArray(File(specDirectory(), "fixtures/redaction/free-text.json").readText())
        for (i in 0 until cases.length()) {
            val once = FreeText.mask(cases.getJSONObject(i).getString("input"))
            assertEquals(once, FreeText.mask(once))
        }
    }

    @Test
    fun anUnterminatedQuoteIsMaskedToTheEnd() {
        assertEquals("password=\"••••", FreeText.mask("password=\"hunter two"))
    }
}
