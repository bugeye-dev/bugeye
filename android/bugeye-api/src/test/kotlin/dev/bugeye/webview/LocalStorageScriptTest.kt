package dev.bugeye.webview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalStorageScriptTest {

    @Test
    fun keyAndValueAreQuotedStringLiterals() {
        val script = localStorageSetScript("a'b", """{"x":1}""")
        assertTrue(script.contains("""localStorage.setItem("a'b",JSON.stringify(v))"""))
        assertTrue(script.contains("""var v="{\"x\":1}";"""))
    }

    @Test
    fun hostileKeyCannotBreakOutOfTheLiteral() {
        val key = "');alert(1);//\"\\\n"
        val script = localStorageSetScript(key, "1")
        val quoted = org.json.JSONObject.quote(key)
        assertTrue(script.contains("setItem($quoted,"))
        assertFalse(script.contains("alert(1);//\"\\\n"))
        assertEquals(1, script.lines().size)
    }

    @Test
    fun hostileValueStaysInsideItsLiteral() {
        val script = localStorageSetScript("k", "1);alert(1);(\"")
        assertFalse(script.contains("(1);alert(1);(\"\")"))
        assertTrue(script.contains("""var v="1);alert(1);(\"";"""))
    }
}
