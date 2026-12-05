package dev.bugeye.runtime.mocking

import dev.bugeye.runtime.persist.Base64Codec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MockRuleMaskingTest {

    private fun respond(
        body: String,
        headers: List<MockHeader> = listOf(MockHeader("Content-Type", "application/json")),
        encoding: MockBodyEncoding = MockBodyEncoding.UTF8,
        match: MockRule.Match = MockRule.Match(url = MockRule.UrlMatch(MockMatchType.CONTAINS, "/x")),
    ) = MockRule(name = "r", match = match, action = MockRule.Action.Respond(200, headers, body, encoding))

    private fun MockRule.respondAction() = action as MockRule.Action.Respond

    @Test
    fun theBodyTokenAndSensitiveResponseHeaderValuesAreMasked() {
        val rule = respond(
            "{\"access_token\":\"eyJ\",\"name\":\"Ann\"}",
            listOf(
                MockHeader("Content-Type", "application/json"),
                MockHeader("Set-Cookie", "sid=1"),
                MockHeader("X-Trace", "t"),
            ),
        )
        val masked = rule.masked().respondAction()
        assertTrue(masked.body.contains("\"access_token\":\"••••\""))
        assertTrue(masked.body.contains("Ann"))
        assertEquals(listOf("application/json", "••••", "t"), masked.headers.map { it.value })
        assertEquals(listOf("Content-Type", "Set-Cookie", "X-Trace"), masked.headers.map { it.name })
        assertTrue(rule.respondAction().body.contains("eyJ"))
    }

    @Test
    fun aBodyWithNothingSensitiveComesBackUnchanged() {
        val text = "{ \"a\" :  1 }"
        assertEquals(text, respond(text).masked().respondAction().body)
    }

    @Test
    fun theBodyIsMaskedByTheRulesOwnContentType() {
        val form = respond("user=a&password=b", listOf(MockHeader("Content-Type", "application/x-www-form-urlencoded")))
        assertEquals("user=a&password=••••", form.masked().respondAction().body)
        val noType = respond("{\"token\":\"t\"}", emptyList())
        assertTrue(noType.masked().respondAction().body.contains("••••"))
    }

    @Test
    fun queryHeaderAndUrlConditionsAreMasked() {
        val match = MockRule.Match(
            url = MockRule.UrlMatch(MockMatchType.PREFIX, "https://u:pw@api.test/x?api_key=k1&a=1"),
            query = listOf(MockCondition("api_key", "k1"), MockCondition("page", "2"), MockCondition("token")),
            headers = listOf(
                MockCondition("Authorization", "Bearer x"),
                MockCondition("Referer", "https://a.test/p?access_token=zz"),
                MockCondition("Accept", "json"),
                MockCondition("X-Any"),
            ),
        )
        val masked = respond("{}", match = match).masked().match
        assertEquals("https://u:••••@api.test/x?api_key=••••&a=1", masked.url.value)
        assertEquals(listOf("••••", "2", null), masked.query.map { it.value })
        assertEquals(
            listOf("••••", "https://a.test/p?access_token=••••", "json", null),
            masked.headers.map {
                it.value
            },
        )
        assertEquals(listOf("api_key", "page", "token"), masked.query.map { it.name })
    }

    @Test
    fun aRelativeUrlValueIsLeftAlone() {
        val match = MockRule.Match(url = MockRule.UrlMatch(MockMatchType.CONTAINS, "/login?token=abc"))
        assertEquals("/login?token=abc", respond("{}", match = match).masked().match.url.value)
    }

    @Test
    fun aBase64BodyThatHoldsTextIsMaskedAndStaysBase64() {
        val body = Base64Codec.encode("{\"password\":\"p\",\"ok\":1}".toByteArray())
        val masked = respond(body, encoding = MockBodyEncoding.BASE64).masked().respondAction()
        assertEquals(MockBodyEncoding.BASE64, masked.bodyEncoding)
        val text = String(Base64Codec.decode(masked.body)!!)
        assertTrue(text, text.contains("\"password\":\"••••\""))
        assertTrue(text.contains("\"ok\":1"))
    }

    @Test
    fun aBase64BodyOfOtherBytesOrNothingSensitiveStaysAsItWas() {
        val binary = Base64Codec.encode(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x10))
        assertEquals(binary, respond(binary, encoding = MockBodyEncoding.BASE64).masked().respondAction().body)
        val plain = Base64Codec.encode("{\"a\":1}".toByteArray())
        assertEquals(plain, respond(plain, encoding = MockBodyEncoding.BASE64).masked().respondAction().body)
    }

    @Test
    fun failAndPassthroughRulesKeepTheirActions() {
        val fail =
            MockRule(
                name = "f",
                match = MockRule.Match(url = MockRule.UrlMatch(value = "/x")),
                action = MockRule.Action.Passthrough,
            )
        assertEquals(fail, fail.masked())
    }
}
