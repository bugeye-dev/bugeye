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

    @Test
    fun scriptReportsOkOrTheReason() {
        val script = localStorageSetScript("k", "1")
        assertTrue(script.contains("return\"ok\""))
        assertTrue(script.contains("return\"error: \"+e"))
    }

    @Test
    fun resultsAreParsedFromTheJsonTheWebViewReturns() {
        assertEquals(true to null, parseStorageResult("\"ok\""))
        assertEquals(false to "SecurityError: denied", parseStorageResult("\"error: SecurityError: denied\""))
        assertEquals(false, parseStorageResult("null").first)
        assertEquals(false, parseStorageResult(null).first)
    }

    private class FakeMain(var onMain: Boolean) {
        val posted = mutableListOf<Runnable>()
        val main = MainThread(isCurrent = { onMain }, post = { posted += it })
    }

    @Test
    fun offMainThreadTheWriteIsPostedNotRunInline() {
        val fake = FakeMain(onMain = false)
        val scripts = mutableListOf<String>()
        var result: Pair<Boolean, String?>? = null
        writeLocalStorage(
            main = fake.main,
            evaluator = { script, callback ->
                scripts += script
                callback("\"ok\"")
            },
            view = null,
            key = "k",
            json = "1",
            onResult = { ok, message -> result = ok to message },
        )
        assertTrue(scripts.isEmpty())
        assertEquals(1, fake.posted.size)

        fake.onMain = true
        fake.posted.single().run()
        assertEquals(1, scripts.size)
        assertEquals(true to null, result)
    }

    @Test
    fun onMainThreadTheWriteRunsInlineAndFailureIsReported() {
        val fake = FakeMain(onMain = true)
        var result: Pair<Boolean, String?>? = null
        writeLocalStorage(
            main = fake.main,
            evaluator = { _, callback -> callback("\"error: SecurityError\"") },
            view = null,
            key = "k",
            json = "1",
            onResult = { ok, message -> result = ok to message },
        )
        assertTrue(fake.posted.isEmpty())
        assertEquals(false to "SecurityError", result)
    }
}
