package dev.bugeye.runtime.privacy

import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture
import dev.bugeye.runtime.network.toCurlCommand
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RedactorTest {

    private fun fixture(name: String): JSONArray {
        val dir = System.getProperty("bugeye.spec.dir") ?: error("bugeye.spec.dir is not set")
        return JSONArray(File(dir, "fixtures/redaction/$name.json").readText())
    }

    private fun <T> JSONArray.each(block: (JSONObject) -> T) = (0 until length()).map { block(getJSONObject(it)) }

    private fun parseOrNull(text: String): Any? = runCatching {
        if (text.trimStart().startsWith("[")) JSONArray(text) else JSONObject(text)
    }.getOrNull()

    /** Structural equality, since the Android stubs on the test classpath have no `similar`. */
    private fun similar(a: Any?, b: Any?): Boolean = when {
        a is JSONObject && b is JSONObject ->
            a.length() == b.length() && a.keys().asSequence().all { b.has(it) && similar(a.get(it), b.get(it)) }

        a is JSONArray && b is JSONArray ->
            a.length() == b.length() && (0 until a.length()).all { similar(a.get(it), b.get(it)) }

        else -> a.toString() == b.toString()
    }

    @Test
    fun nameVectors() {
        val cases = fixture("names").each { it.getString("name") to it.getBoolean("sensitive") }
        assertTrue(cases.isNotEmpty())
        cases.forEach { (name, sensitive) -> assertEquals(name, sensitive, Redactor.isSensitiveName(name)) }
    }

    @Test
    fun urlVectors() {
        val cases = fixture("urls").each { it.getString("input") to it.getString("expected") }
        assertTrue(cases.isNotEmpty())
        cases.forEach { (input, expected) -> assertEquals(input, expected, Redactor.maskUrl(input)) }
    }

    @Test
    fun headerVectors() {
        val cases = fixture("headers")
        assertTrue(cases.length() > 0)
        cases.each {
            val name = it.getString("name")
            val value = it.getString("value")
            assertEquals(name, it.getString("expected"), Redactor.maskHeaderValue(name, value))
            assertEquals(name, it.getString("expected"), Redactor.maskHeaders(listOf(name to value)).single().second)
        }
    }

    @Test
    fun bodyVectors() {
        val cases = fixture("bodies")
        assertTrue(cases.length() > 0)
        cases.each { case ->
            val input = case.getString("input")
            val expected = case.getString("expected")
            val contentType = case.optString("contentType").ifEmpty { null }
            val actual = Redactor.maskBody(input, contentType)
            val parsedExpected = parseOrNull(expected)
            val parsedActual = parseOrNull(actual)
            if (expected != input && parsedExpected != null && parsedActual != null) {
                assertTrue("$input -> $actual", similar(parsedExpected, parsedActual))
            } else {
                assertEquals(input, expected, actual)
            }
        }
    }

    @Test(timeout = 5_000)
    fun longValueBeforeSensitiveKeyIsStillMasked() {
        val text = "{\"blob\":\"" + "a".repeat(200_000) + "\",\"access_token\":\"zzz\","
        val out = Redactor.maskBody(text)
        assertFalse(out.contains("zzz"))
        assertTrue(out.contains("\"access_token\":\"${Redactor.MASK}\""))
    }

    @Test(timeout = 5_000)
    fun longUnterminatedSensitiveValueIsMaskedToTheEnd() {
        val out = Redactor.maskBody("{\"access_token\":\"" + "z".repeat(700_000))
        assertEquals("{\"access_token\":\"${Redactor.MASK}", out)
    }

    @Test(timeout = 5_000)
    fun deeplyNestedJsonDoesNotThrow() {
        val text = "[".repeat(200_000) + "{\"password\":\"p\"}"
        assertFalse(Redactor.maskBody(text).contains("\"p\""))
    }

    @Test(timeout = 5_000)
    fun manyEscapedQuotesStayLinear() {
        val text = "\"" + "\\\"".repeat(300_000)
        Redactor.maskBody(text)
    }

    @Test
    fun onlyStrictRfc8259JsonCountsAsJson() {
        for (valid in listOf(
            """{}""",
            "[]",
            """ {"a" : [1, -2.5e+3, true, false, null, "x\u00e9\n"]} """,
            "[[],{}]",
            "[0]",
        )) {
            assertTrue(valid, Redactor.isJsonContainer(valid))
        }
        val lenient = listOf(
            "{'a':'b'}", """{"a":1,}""", "[1,2,]", "{a:1}", """{"a":1} trailing""", "{\"a\":1}{\"b\":2}",
            "{\"a\":1 // note\n}", "{\"a\":1 /* note */}", "{\"a\":01}", "{\"a\":+1}", "{\"a\":.5}", "{\"a\":NaN}",
            "{\"a\":0x10}", "{\"a\":\"line\nbreak\"}", """{"a":"bad \x escape"}""", """{"a":"\u12"}""",
            "{\"a\"=1}", "{\"a\":1;\"b\":2}", "[1 2]", "{\"a\":1,,\"b\":2}", "\u00A0{}", "\uFEFF{}", "{", "[1,", "",
            "\"just a string\"", "42",
        )
        for (text in lenient) assertFalse(text, Redactor.isJsonContainer(text))
    }

    @Test
    fun jsonNestedBeyondTheDepthLimitIsNotJson() {
        assertTrue(Redactor.isJsonContainer("[".repeat(StrictJson.MAX_DEPTH) + "]".repeat(StrictJson.MAX_DEPTH)))
        assertFalse(
            Redactor.isJsonContainer("[".repeat(StrictJson.MAX_DEPTH + 1) + "]".repeat(StrictJson.MAX_DEPTH + 1)),
        )
    }

    @Test
    fun singleQuotedKeysAndValuesAreMaskedByTheTextScanner() {
        assertEquals(
            "{'access_token':'${Redactor.MASK}','keep':'me'}",
            Redactor.maskBody("{'access_token':'abc','keep':'me'}"),
        )
        assertEquals("{'password': \"${Redactor.MASK}\"}", Redactor.maskBody("{'password': \"p\"}"))
    }

    @Test
    fun aTrailingCommaStillMasksThroughTheTextScanner() {
        assertEquals("""{"access_token":"${Redactor.MASK}",}""", Redactor.maskBody("""{"access_token":"abc",}"""))
        assertEquals("""[{"password":"${Redactor.MASK}"},]""", Redactor.maskBody("""[{"password":"p"},]"""))
    }

    @Test
    fun commentsAndTrailingTextStillMaskThroughTheTextScanner() {
        assertEquals(
            "{\"a\":1, // note\n\"token\":\"${Redactor.MASK}\"}",
            Redactor.maskBody("{\"a\":1, // note\n\"token\":\"x\"}"),
        )
        assertEquals("""{"password":"${Redactor.MASK}"} trailing""", Redactor.maskBody("""{"password":"p"} trailing"""))
    }

    @Test
    fun aLoneApostropheNeverEndsTheScan() {
        assertEquals(
            """it's cut {"access_token":"${Redactor.MASK}""",
            Redactor.maskBody("""it's cut {"access_token":"abc"""),
        )
        assertEquals("""don't {"password":"${Redactor.MASK}"}""", Redactor.maskBody("""don't {"password":"p"}"""))
    }

    @Test
    fun aStringifiedBodyThatIsNotStrictJsonIsLeftAlone() {
        val text = """{"payload":"{'a':1,}"}"""
        assertEquals(text, Redactor.maskBody(text))
    }

    @Test
    fun cleanJsonIsReturnedByteForByte() {
        val clean = """{ "a" :  1.10, "n":10000000000000000000 }"""
        assertEquals(clean, Redactor.maskBody(clean, "application/json"))
    }

    @Test
    fun standardChallengeHeadersStayReadable() {
        val masked = Redactor.maskHeaders(
            listOf(
                "Access-Control-Allow-Credentials" to "true",
                "WWW-Authenticate" to "Bearer error=\"invalid_token\"",
                "proxy-authenticate" to "Basic",
                "Authorization" to "Bearer abc",
                "Proxy-Authorization" to "Basic x",
                "Set-Cookie" to "a=1",
            ),
        )
        assertEquals(
            listOf(
                "Access-Control-Allow-Credentials" to "true",
                "WWW-Authenticate" to "Bearer error=\"invalid_token\"",
                "proxy-authenticate" to "Basic",
                "Authorization" to Redactor.MASK,
                "Proxy-Authorization" to Redactor.MASK,
                "Set-Cookie" to Redactor.MASK,
            ),
            masked,
        )
    }

    @Test
    fun headerNamesUseTheSameRule() {
        val masked = Redactor.maskHeaders(
            listOf(
                "AUTHORIZATION" to "Bearer abc",
                "X-CSRF-Token" to "c",
                "X-Amz-Security-Token" to "a",
                "X-Session-Id" to "s",
                "Set-Cookie" to "a=1",
                "Set-Cookie" to "b=2",
                "Accept" to "application/json",
                "X-Authority-Hint" to "kept",
            ),
        )
        assertEquals(
            listOf(
                "AUTHORIZATION" to Redactor.MASK,
                "X-CSRF-Token" to Redactor.MASK,
                "X-Amz-Security-Token" to Redactor.MASK,
                "X-Session-Id" to Redactor.MASK,
                "Set-Cookie" to Redactor.MASK,
                "Set-Cookie" to Redactor.MASK,
                "Accept" to "application/json",
                "X-Authority-Hint" to "kept",
            ),
            masked,
        )
    }

    @Test
    fun maskedCaptureCoversTruncatedAndIncompleteBodies() {
        val cut = """{"user":"u","access_token":"abc"""
        assertEquals(
            BodyCapture.Truncated("""{"user":"u","access_token":"••••""", 99),
            Redactor.maskCapture(BodyCapture.Truncated(cut, 99), "application/json"),
        )
        assertEquals(
            BodyCapture.Incomplete("<a>\"password\": \"p\"</a>".replace("p\"", "••••\""), 5),
            Redactor.maskCapture(BodyCapture.Incomplete("<a>\"password\": \"p\"</a>", 5), "application/xml"),
        )
    }

    private fun exchange(
        method: String = "POST",
        url: String = "https://x.test/login?token=abc",
        headers: List<Pair<String, String>>,
        body: BodyCapture,
    ) = HttpExchange(
        id = 1, startedAtMillis = 0, method = method, url = url, host = "x.test", path = "/login",
        requestHeaders = headers, requestBody = body, responseCode = 200, responseMessage = "OK",
        responseHeaders = emptyList(), responseBody = BodyCapture.Absent, durationMillis = 1,
    )

    @Test
    fun curlIsMaskedByDefaultAndUnmaskedOnRequest() {
        val exchange = exchange(
            headers = listOf("Authorization" to "Bearer abc", "Content-Type" to "application/json"),
            body = BodyCapture.Captured("""{"password":"p"}""", 16),
        )
        val masked = exchange.toCurlCommand()
        assertFalse(masked.contains("Bearer abc"))
        assertFalse(masked.contains("abc"))
        assertFalse(masked.contains("\"p\""))
        assertTrue(masked.contains("Content-Type: application/json"))

        val raw = exchange.toCurlCommand(masked = false)
        assertTrue(raw.contains("Bearer abc"))
        assertTrue(raw.contains("token=abc"))
    }

    @Test
    fun curlRepeatsDuplicateHeadersAndKeepsContentLength() {
        val exchange = exchange(
            url = "https://x.test/p",
            headers = listOf(
                "Cookie" to "a=1",
                "Cookie" to "b=2",
                "X-Tag" to "one",
                "X-Tag" to "two",
                "Content-Length" to "2",
            ),
            body = BodyCapture.Captured("{}", 2),
        )
        val raw = exchange.toCurlCommand(masked = false)
        assertEquals(2, Regex("-H 'X-Tag: ").findAll(raw).count())
        assertTrue(raw.contains("-H 'Cookie: a=1'") && raw.contains("-H 'Cookie: b=2'"))
        assertTrue(raw.contains("-H 'Content-Length: 2'"))
        val masked = exchange.toCurlCommand()
        assertEquals(2, Regex("-H 'Cookie: ••••'").findAll(masked).count())
        assertTrue(masked.contains("-H 'Content-Length: 2'"))
    }

    @Test
    fun maskedCurlDropsContentLengthWhenTheBodyChanged() {
        val exchange = exchange(
            url = "https://x.test/p",
            headers = listOf("Content-Length" to "16"),
            body = BodyCapture.Captured("""{"password":"p"}""", 16),
        )
        assertFalse(exchange.toCurlCommand().contains("Content-Length"))
        assertTrue(exchange.toCurlCommand(masked = false).contains("Content-Length: 16"))
    }

    @Test
    fun formBodiesAreMasked() {
        val exchange = exchange(
            headers = listOf("Content-Type" to "application/x-www-form-urlencoded"),
            body = BodyCapture.Captured("user=u&password=p", 17),
        )
        val body = Redactor.mask(exchange).requestBody as BodyCapture.Captured
        assertEquals("user=u&password=${Redactor.MASK}", body.content)
    }
}
