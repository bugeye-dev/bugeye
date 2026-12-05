package dev.bugeye.runtime.privacy

import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture
import dev.bugeye.runtime.network.toCurlCommand
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RedactorTest {

    @Test
    fun headersMatchExactlyAndIgnoreCase() {
        val masked = Redactor.maskHeaders(
            mapOf(
                "AUTHORIZATION" to "Bearer abc",
                "Cookie" to "a=b",
                "set-cookie" to "a=b",
                "X-Api-Key" to "k",
                "Proxy-Authorization" to "p",
                "x-auth-token" to "t",
                "Accept" to "application/json",
                "X-Authorization-Hint" to "kept",
            )
        )
        assertEquals(Redactor.MASK, masked["AUTHORIZATION"])
        assertEquals(Redactor.MASK, masked["Cookie"])
        assertEquals(Redactor.MASK, masked["set-cookie"])
        assertEquals(Redactor.MASK, masked["X-Api-Key"])
        assertEquals(Redactor.MASK, masked["Proxy-Authorization"])
        assertEquals(Redactor.MASK, masked["x-auth-token"])
        assertEquals("application/json", masked["Accept"])
        assertEquals("kept", masked["X-Authorization-Hint"])
    }

    @Test
    fun keysMatchBySubstring() {
        listOf("access_token", "Password", "userPasswd", "client_secret", "otp", "apiKey", "API_KEY",
            "authCode", "sessionId", "cookies", "credentials").forEach {
            assertTrue(it, Redactor.isSensitiveKey(it))
        }
        listOf("name", "page", "email", "id").forEach { assertFalse(it, Redactor.isSensitiveKey(it)) }
    }

    @Test
    fun urlQueryValuesAreMaskedAndFragmentKept() {
        val masked = Redactor.maskUrl("https://x.test/p?page=2&access_token=abc&Q=1#frag")
        assertEquals("https://x.test/p?page=2&access_token=${Redactor.MASK}&Q=1#frag", masked)
        assertEquals("https://x.test/p", Redactor.maskUrl("https://x.test/p"))
        assertEquals("https://x.test/p?flag&b=1", Redactor.maskUrl("https://x.test/p?flag&b=1"))
    }

    @Test
    fun percentEncodedKeysAreDecodedBeforeMatching() {
        assertEquals("a?%74oken=${Redactor.MASK}", Redactor.maskUrl("a?%74oken=1"))
    }

    @Test
    fun jsonKeysAreMaskedAtAnyDepth() {
        val masked = JSONObject(
            Redactor.maskJson("""{"user":"u","password":"p","nested":{"refreshToken":"r","list":[{"secret":1,"ok":2}]}}""")
        )
        assertEquals("u", masked.getString("user"))
        assertEquals(Redactor.MASK, masked.getString("password"))
        val nested = masked.getJSONObject("nested")
        assertEquals(Redactor.MASK, nested.getString("refreshToken"))
        val item = nested.getJSONArray("list").getJSONObject(0)
        assertEquals(Redactor.MASK, item.getString("secret"))
        assertEquals(2, item.getInt("ok"))
    }

    @Test
    fun nonJsonAndCleanJsonAreReturnedUntouched() {
        assertEquals("plain password=1", Redactor.maskJson("plain password=1"))
        val clean = """{ "a" :  1 }"""
        assertEquals(clean, Redactor.maskJson(clean))
        assertEquals(null, Redactor.maskJsonOrNull("not json"))
    }

    @Test
    fun oversizedJsonIsNotParsed() {
        val big = """{"password":"${"x".repeat(Redactor.MAX_PARSED_BODY_CHARS)}"}"""
        assertEquals(big, Redactor.maskJson(big))
    }

    @Test
    fun curlIsMaskedByDefaultAndUnmaskedOnRequest() {
        val exchange = HttpExchange(
            id = 1, startedAtMillis = 0, method = "POST",
            url = "https://x.test/login?token=abc",
            host = "x.test", path = "/login",
            requestHeaders = mapOf("Authorization" to "Bearer abc", "Content-Type" to "application/json"),
            requestBody = BodyCapture.Captured("""{"password":"p"}""", 16),
            responseCode = 200, responseMessage = "OK", responseHeaders = emptyMap(),
            responseBody = BodyCapture.Absent, durationMillis = 1,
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
    fun formBodiesAreMasked() {
        val exchange = HttpExchange(
            id = 1, startedAtMillis = 0, method = "POST", url = "https://x.test/", host = "x.test", path = "/",
            requestHeaders = mapOf("Content-Type" to "application/x-www-form-urlencoded"),
            requestBody = BodyCapture.Captured("user=u&password=p", 17),
            responseCode = null, responseMessage = null, responseHeaders = emptyMap(),
            responseBody = BodyCapture.Absent, durationMillis = 1,
        )
        val body = Redactor.mask(exchange).requestBody as BodyCapture.Captured
        assertEquals("user=u&password=${Redactor.MASK}", body.content)
    }
}
