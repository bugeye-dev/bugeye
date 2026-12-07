package dev.bugeye.runtime.json

import dev.bugeye.runtime.persist.FieldCap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonFormatterTest {

    private fun pretty(text: String): String = checkNotNull(JsonFormatter.formattedText(text)) {
        "not formatted: $text"
    }

    private fun failure(text: String): JsonError = checkNotNull(JsonFormatter.validate(text)) { "valid: $text" }

    @Test
    fun keepsKeysInTheirOrder() {
        assertEquals(
            "{\n  \"b\": 1,\n  \"a\": 2,\n  \"c\": {\n    \"z\": true,\n    \"y\": null\n  }\n}",
            pretty("""{"b":1,"a":2,"c":{"z":true,"y":null}}"""),
        )
    }

    @Test
    fun keepsNumbersAsReceived() {
        assertEquals(
            "[\n  1.0,\n  1e3,\n  12345678901234567890,\n  -0.5E-7,\n  0\n]",
            pretty("[1.0, 1e3,12345678901234567890 ,-0.5E-7,0]"),
        )
    }

    @Test
    fun keepsUnicodeAndEscapesAsReceived() {
        val escaped = "caf" + '\\' + "u00e9"
        val text = """{"name":"$escaped","plain":"café","emoji":"😀","quote":"a\"b\\c\/d","line":"x\ny"}"""
        assertEquals(
            "{\n  \"name\": \"$escaped\",\n  \"plain\": \"café\",\n  \"emoji\": \"😀\",\n" +
                "  \"quote\": \"a\\\"b\\\\c\\/d\",\n  \"line\": \"x\\ny\"\n}",
            pretty(text),
        )
    }

    @Test
    fun emptyContainersStayOnOneLine() {
        assertEquals("{\n  \"a\": {},\n  \"b\": []\n}", pretty("""{"a":{ },"b":[  ]}"""))
        assertEquals("[]", pretty(" [ ] "))
    }

    @Test
    fun nestsDeeplyUpToTheLimit() {
        val deepest = "[".repeat(JsonFormatter.MAX_DEPTH) + "]".repeat(JsonFormatter.MAX_DEPTH)
        assertTrue(JsonFormatter.format(deepest) is JsonOutcome.Formatted)
        val lines = (JsonFormatter.format("[[[1]]]") as JsonOutcome.Formatted).lines
        assertEquals(listOf(0, 1, 2, 3, 2, 1, 0), lines.depths.toList())

        val tooDeep = "[".repeat(JsonFormatter.MAX_DEPTH + 1) + "]".repeat(JsonFormatter.MAX_DEPTH + 1)
        assertSame(JsonOutcome.TooDeep, JsonFormatter.format(tooDeep))
        assertEquals(JsonDocument.TOO_DEEP_NOTE, JsonDocument.make(tooDeep).note)
    }

    @Test
    fun reportsWhereAndWhyTextIsInvalid() {
        assertEquals(JsonError(1, 8, "expected a key"), failure("""{"a":1,}"""))
        assertEquals(JsonError(1, 6, "expected ':'"), failure("""{"a" 1}"""))
        assertEquals(JsonError(1, 8, "expected ','"), failure("""{"a":1 "b":2}"""))
        assertEquals(JsonError(1, 5, "unexpected end"), failure("[1,2"))
        assertEquals(JsonError(1, 6, "unterminated string"), failure("""{"a":"x"""))
        assertEquals(JsonError(1, 6, "unterminated string"), failure("{\"a\":\"x\ny\"}"))
        assertEquals(JsonError(1, 6, "expected a value"), failure("""{"a":tru}"""))
        assertEquals(JsonError(1, 7, "expected ','"), failure("""{"a":01}"""))
        assertEquals(JsonError(1, 6, "invalid number"), failure("""{"a":-}"""))
        assertEquals(JsonError(1, 7, "invalid escape"), failure("""{"a":"\x"}"""))
        assertEquals(JsonError(1, 4, "control character in string"), failure("[\"a\u0001\"]"))
        assertEquals(JsonError(1, 4, "unexpected text after the JSON"), failure("{} x"))
        assertEquals(JsonError(3, 3, "expected ','"), failure("{\n  \"a\": 1\n  \"b\": 2\n}"))
        assertEquals("Error at line 3, column 3: expected ','", failure("{\n  \"a\": 1\n  \"b\": 2\n}").description)
    }

    @Test
    fun columnsCountCodePoints() {
        assertEquals(JsonError(1, 6, "expected a value"), failure("{\"😀\":x}"))
    }

    @Test
    fun textThatIsNotJsonIsShownAsReceivedWithoutANote() {
        for (text in listOf("hello", "42", "\"ok\"", "<html></html>", "a=1&b=2")) {
            val document = JsonDocument.make(text)
            assertFalse(document.isJson)
            assertNull(document.note)
            assertEquals(text, document.copyText)
        }
    }

    @Test
    fun invalidOrTruncatedJsonIsShownAsReceived() {
        val invalid = JsonDocument.make("""{"a":1,""")
        assertFalse(invalid.isJson)
        assertEquals(JsonDocument.NOT_VALID_NOTE, invalid.note)
        assertEquals("""{"a":1,""", invalid.copyText)

        val capped = JsonDocument.make("""{"a":"long""" + FieldCap.MARKER)
        assertFalse(capped.isJson)
        assertNull(capped.note)
    }

    @Test
    fun copyIsTheFormattedTextWithItsIndent() {
        val document = JsonDocument.make("""{"a":[1,{"b":"c"}]}""")
        assertTrue(document.isJson)
        assertEquals("{\n  \"a\": [\n    1,\n    {\n      \"b\": \"c\"\n    }\n  ]\n}", document.copyText)
        assertEquals(document.copyText, JsonFormatter.formattedText("""{"a":[1,{"b":"c"}]}"""))
    }

    @Test
    fun indentedTextPrefixesEveryLineAfterTheFirst() {
        assertEquals("{\n    \"a\": 1\n  }", JsonFormatter.formattedText("""{"a":1}""", indent = "  "))
    }

    @Test
    fun longLinesBecomeSeveralRows() {
        val value = "x".repeat(3_000)
        val document = JsonDocument.make("""{"k":"$value"}""")
        assertTrue(document.rowCount > 3)
        assertFalse(document.rowContinues(1))
        assertTrue(document.rowContinues(2))
        for (row in 0 until document.rowCount) {
            assertTrue(document.rowEnd(row) - document.rowStart(row) <= JsonDocument.MAX_ROW_CHARS)
        }
        assertEquals("{\n  \"k\": \"$value\"\n}", document.copyText)
    }

    @Test
    fun plainTextDropsCarriageReturnsFromRows() {
        val document = JsonDocument.make("a\r\nb\n\nc")
        assertEquals(4, document.rowCount)
        assertEquals("a", document.text.substring(document.rowStart(0), document.rowEnd(0)))
        assertEquals("", document.text.substring(document.rowStart(2), document.rowEnd(2)))
    }

    @Test
    fun formattedRunsColourKeysStringsNumbersAndLiterals() {
        val document = JsonDocument.make("""{"k":"v","n":-1.5,"t":true,"z":null}""")
        val runs = (0 until document.spans.size).map {
            document.text.substring(document.spans.starts[it], document.spans.ends[it]) to document.spans.token(it)
        }
        assertEquals(
            listOf(
                "\"k\"" to JsonToken.KEY,
                "\"v\"" to JsonToken.STRING,
                "\"n\"" to JsonToken.KEY,
                "-1.5" to JsonToken.NUMBER,
                "\"t\"" to JsonToken.KEY,
                "true" to JsonToken.LITERAL,
                "\"z\"" to JsonToken.KEY,
                "null" to JsonToken.LITERAL,
            ),
            runs,
        )
    }

    @Test
    fun tokenizerColoursTextBeingTyped() {
        val line = """  "id": 42, "ok": false, "at": "2026", "x": 3px, "n": nullish"""
        val spans = JsonTokenizer.scan(line)
        val runs = (0 until spans.size).map { line.substring(spans.starts[it], spans.ends[it]) to spans.token(it) }
        assertEquals(
            listOf(
                "\"id\"" to JsonToken.KEY,
                "42" to JsonToken.NUMBER,
                "\"ok\"" to JsonToken.KEY,
                "false" to JsonToken.LITERAL,
                "\"at\"" to JsonToken.KEY,
                "\"2026\"" to JsonToken.STRING,
                "\"x\"" to JsonToken.KEY,
                "\"n\"" to JsonToken.KEY,
            ),
            runs,
        )
    }

    @Test
    fun anUnclosedStringStopsAtTheEndOfItsLine() {
        val text = "{\"a\": \"open\n\"b\": 1}"
        val spans = JsonTokenizer.scan(text)
        val runs = (0 until spans.size).map { text.substring(spans.starts[it], spans.ends[it]) to spans.token(it) }
        assertEquals(
            listOf(
                "\"a\"" to JsonToken.KEY,
                "\"open" to JsonToken.STRING,
                "\"b\"" to JsonToken.KEY,
                "1" to JsonToken.NUMBER,
            ),
            runs,
        )
    }
}
