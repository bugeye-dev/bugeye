package dev.bugeye.runtime.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

internal class HeaderNameBreakTest {
    private val width = { text: String -> text.length }

    @Test
    fun breaksOnlyAfterHyphens() {
        assertEquals(
            "access-control-\nallow-\ncredentials",
            breakAfterHyphens("access-control-allow-credentials", 15, width),
        )
    }

    @Test
    fun keepsANameThatFitsOnOneLine() {
        assertEquals("content-type", breakAfterHyphens("content-type", 20, width))
    }

    @Test
    fun aPartWiderThanTheColumnCannotFit() {
        assertNull(breakAfterHyphens("access-control-allow-credentials", 10, width))
    }

    @Test
    fun aNameWithoutHyphensIsOnePart() {
        assertEquals("authorization", breakAfterHyphens("authorization", 13, width))
        assertNull(breakAfterHyphens("authorization", 12, width))
    }
}
