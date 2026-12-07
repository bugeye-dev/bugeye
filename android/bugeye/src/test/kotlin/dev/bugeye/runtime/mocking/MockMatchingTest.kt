package dev.bugeye.runtime.mocking

import dev.bugeye.mocking.FailKind
import dev.bugeye.mocking.MockOutcome
import dev.bugeye.runtime.persist.Base64Codec
import dev.bugeye.runtime.persist.StorageDir
import dev.bugeye.runtime.persist.settle
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MockMatchingTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun rule(
        type: MockMatchType,
        value: String,
        caseSensitive: Boolean = false,
        method: String? = null,
        query: List<MockCondition> = emptyList(),
        headers: List<MockCondition> = emptyList(),
        enabled: Boolean = true,
        action: MockRule.Action = MockRule.Action.Passthrough,
    ) = MockRule(
        name = "r",
        enabled = enabled,
        match = MockRule.Match(method, MockRule.UrlMatch(type, value, caseSensitive), query, headers),
        action = action,
    )

    private val url = "https://api.example.com/v1/items/42?page=2&debug&q=red%20shoes"

    private fun MockRule.matches(method: String, url: String, headers: Map<String, String>) =
        matches(method, url, headers.map { it.key to it.value })

    @Test
    fun aCatastrophicRegexIsNoMatchAndMarkedTooSlow() {
        val slow = rule(MockMatchType.REGEX, "(.*a){12}$") // the JVM short-circuits (a+)+$
        val input = "a".repeat(30) + "!"
        assertFalse(slow.isRegexTooSlow)
        assertFalse(slow.matches("GET", input))
        assertTrue(slow.isRegexTooSlow)
        assertFalse(slow.matches("GET", input))
        assertTrue(slow.isRegexTooSlow)

        val edited = slow.copy(match = slow.match.copy(url = slow.match.url.copy(value = "a+!")))
        assertFalse(edited.isRegexTooSlow)
        assertTrue(edited.matches("GET", input))
    }

    private fun <T> onSmallStack(block: () -> T): T {
        var result: Result<T>? = null
        val thread = Thread(null, { result = runCatching(block) }, "small-stack", 256 * 1024)
        thread.start()
        thread.join()
        return result!!.getOrThrow()
    }

    @Test
    fun aRegexThatOverflowsTheStackIsNoMatchAndMarkedBroken() {
        val overflowing = rule(MockMatchType.REGEX, "(?:a|b)*c")
        val long = "https://a.test/" + "ab".repeat(100_000)
        assertFalse(onSmallStack { overflowing.matches("GET", long) })
        assertTrue(overflowing.isRegexBroken)
        assertFalse(overflowing.isRegexTooSlow)
        assertFalse(overflowing.matches("GET", "https://a.test/abc"))
    }

    @Test
    fun aBrokenRuleNeverStopsTheRulesAfterIt() {
        val book = MockBook(StorageDir { folder.root })
        val overflowing = rule(MockMatchType.REGEX, "(?:a|b)*c")
        val good = rule(MockMatchType.CONTAINS, "/ok", action = MockRule.Action.Fail(FailKind.TIMEOUT))
        book.append(listOf(overflowing, good))
        val long = "https://a.test/ok" + "ab".repeat(100_000)
        val matched = onSmallStack { book.firstMatch("GET", long) }
        assertEquals(good.id, matched?.id)
        assertTrue(book.firstMatch("GET", "https://a.test/ok")?.id == good.id)
    }

    @Test
    fun normalRegexesStillMatchAndAPatternOver1000CharactersNeverDoes() {
        val normal = rule(MockMatchType.REGEX, "/items/\\d+")
        assertTrue(normal.matches("GET", "https://a.test/items/42"))
        assertFalse(normal.matches("GET", "https://a.test/other"))
        assertFalse(normal.isRegexTooSlow)

        val long = "a".repeat(1_001)
        assertFalse(rule(MockMatchType.REGEX, long).matches("GET", long))
        val limit = "a".repeat(1_000)
        assertTrue(rule(MockMatchType.REGEX, limit).matches("GET", limit))
    }

    @Test
    fun aRegexRuleThatCanNeverMatchIsFlaggedForTheList() {
        assertFalse(rule(MockMatchType.REGEX, "/items/\\d+").cannotMatch)
        assertFalse(rule(MockMatchType.CONTAINS, "(").cannotMatch)
        assertTrue(rule(MockMatchType.REGEX, "(").cannotMatch)
        assertTrue(rule(MockMatchType.REGEX, "a".repeat(1_001)).cannotMatch)
        val slow = rule(MockMatchType.REGEX, "(.*a){12}$")
        slow.matches("GET", "a".repeat(30) + "!")
        assertTrue(slow.cannotMatch)
    }

    @Test
    fun eachMatchType() {
        assertTrue(rule(MockMatchType.CONTAINS, "/v1/items").matches("GET", url))
        assertFalse(rule(MockMatchType.CONTAINS, "/v2/").matches("GET", url))
        assertTrue(rule(MockMatchType.EXACT, url).matches("GET", url))
        assertFalse(rule(MockMatchType.EXACT, "https://api.example.com/v1/items/42").matches("GET", url))
        assertTrue(rule(MockMatchType.PREFIX, "https://api.example.com/v1").matches("GET", url))
        assertFalse(rule(MockMatchType.PREFIX, "api.example.com").matches("GET", url))
        assertTrue(rule(MockMatchType.REGEX, """/items/\d+\?""").matches("GET", url))
        assertTrue("an unanchored find", rule(MockMatchType.REGEX, "items").matches("GET", url))
        assertFalse(rule(MockMatchType.REGEX, "^/v1").matches("GET", url))
    }

    @Test
    fun caseInsensitiveByDefaultAndCaseSensitiveOnRequest() {
        for (type in MockMatchType.entries) {
            val value = when (type) {
                MockMatchType.EXACT -> url.uppercase()
                MockMatchType.PREFIX -> "HTTPS://API"
                else -> "/V1/ITEMS"
            }
            assertTrue("$type should ignore case", rule(type, value).matches("GET", url))
            assertFalse("$type should honour caseSensitive", rule(type, value, caseSensitive = true).matches("GET", url))
        }
    }

    @Test
    fun anEmptyValueNeverMatches() {
        for (type in MockMatchType.entries) {
            assertFalse("$type", rule(type, "").matches("GET", url))
            assertFalse("$type even against an empty URL", rule(type, "").matches("GET", ""))
        }
    }

    @Test
    fun anInvalidRegexNeverMatches() {
        assertFalse(rule(MockMatchType.REGEX, "([unclosed").matches("GET", "([unclosed"))
    }

    @Test
    fun methodAbsentMatchesAnyAndOtherwiseMustAgree() {
        assertTrue(rule(MockMatchType.CONTAINS, "items").matches("DELETE", url))
        assertTrue(rule(MockMatchType.CONTAINS, "items", method = "POST").matches("POST", url))
        assertFalse(rule(MockMatchType.CONTAINS, "items", method = "POST").matches("GET", url))
    }

    @Test
    fun disabledRulesNeverMatch() {
        assertFalse(rule(MockMatchType.CONTAINS, "items", enabled = false).matches("GET", url))
    }

    @Test
    fun queryConditionsAllMustHoldAndAbsentValueMeansAny() {
        fun matches(vararg query: MockCondition) = rule(MockMatchType.CONTAINS, "items", query = query.toList()).matches("GET", url)
        assertTrue(matches(MockCondition("page", "2")))
        assertTrue("any value", matches(MockCondition("page")))
        assertTrue("a name without a value is present", matches(MockCondition("debug")))
        assertTrue("values are percent-decoded", matches(MockCondition("q", "red shoes")))
        assertTrue(matches(MockCondition("page", "2"), MockCondition("debug")))
        assertFalse(matches(MockCondition("page", "3")))
        assertFalse(matches(MockCondition("missing")))
        assertFalse("all must hold", matches(MockCondition("page", "2"), MockCondition("missing")))
    }

    @Test
    fun queryComparisonIsCaseSensitiveAndPlusIsNotASpace() {
        val plus = "https://a.test/s?q=red+shoes&Name=v"
        fun matches(condition: MockCondition) = rule(MockMatchType.CONTAINS, "/s", query = listOf(condition)).matches("GET", plus)
        assertTrue(matches(MockCondition("q", "red+shoes")))
        assertFalse("+ is not a space", matches(MockCondition("q", "red shoes")))
        assertFalse("names are case sensitive", matches(MockCondition("name", "v")))
        assertFalse("values are case sensitive", matches(MockCondition("Name", "V")))
        assertTrue(rule(MockMatchType.CONTAINS, "/s", query = listOf(MockCondition("a b", "é")))
            .matches("GET", "https://a.test/s?a%20b=%C3%A9"))
    }

    @Test
    fun aRepeatedQueryNameIsSatisfiedByAnyOccurrence() {
        val repeated = "https://a.test/s?tag=a&tag=b"
        fun matches(value: String) = rule(MockMatchType.CONTAINS, "/s", query = listOf(MockCondition("tag", value))).matches("GET", repeated)
        assertTrue(matches("b"))
        assertTrue(matches("a"))
        assertFalse(matches("c"))
    }

    @Test
    fun queryIgnoresTheFragment() {
        assertFalse(rule(MockMatchType.CONTAINS, "/s", query = listOf(MockCondition("x"))).matches("GET", "https://a.test/s#x=1"))
    }

    @Test
    fun aBadPercentEscapeIsKeptAsItWas() {
        assertEquals("100%zz", MockRule.percentDecode("100%zz"))
        assertEquals("%", MockRule.percentDecode("%"))
        assertEquals("a b", MockRule.percentDecode("a%20b"))
    }

    @Test
    fun headerConditionsAreCaseInsensitiveOnNameAndExactOnValue() {
        val headers = mapOf("x-test" to "1", "Accept" to "application/json")
        fun matches(vararg conditions: MockCondition) = rule(MockMatchType.CONTAINS, "items", headers = conditions.toList()).matches("GET", url, headers)
        assertTrue(matches(MockCondition("X-Test", "1")))
        assertTrue(matches(MockCondition("accept")))
        assertFalse(matches(MockCondition("X-Test", "2")))
        assertFalse("exactly equal", matches(MockCondition("X-Test", "1 ")))
        assertFalse(matches(MockCondition("Authorization")))
        assertFalse(matches(MockCondition("X-Test", "1"), MockCondition("Authorization")))
    }

    private fun book() = MockBook(StorageDir { folder.root })

    @Test
    fun theFirstEnabledMatchInListOrderWins() {
        val book = book()
        val off = rule(MockMatchType.CONTAINS, "items", enabled = false).copy(name = "disabled")
        val first = rule(MockMatchType.CONTAINS, "items", action = MockRule.Action.Fail(FailKind.TIMEOUT)).copy(name = "first")
        val second = rule(MockMatchType.CONTAINS, "/v1").copy(name = "second")
        listOf(off, first, second).forEach(book::upsert)
        assertEquals("first", book.firstMatch("GET", url)?.name)
        book.setEnabled(first.id, false)
        assertEquals("second", book.firstMatch("GET", url)?.name)
        book.setEnabled(second.id, false)
        assertNull(book.firstMatch("GET", url))
        settle()
    }

    @Test
    fun rulesSurviveARelaunchInOrderWithTheSameIds() {
        val book = book()
        val ids = (1..3).map { index ->
            rule(MockMatchType.CONTAINS, "/$index").also(book::upsert).id
        }
        settle()
        val relaunched = book()
        settle()
        assertEquals(ids, relaunched.rules.value.map { it.id })
        assertTrue(ids.all { it == it.lowercase() && it.length == 36 })
    }

    @Test
    fun deleteAndEditPersist() {
        val book = book()
        val a = rule(MockMatchType.CONTAINS, "/a")
        val b = rule(MockMatchType.CONTAINS, "/b")
        book.upsert(a)
        book.upsert(b)
        book.upsert(a.copy(name = "renamed"))
        book.delete(b.id)
        settle()
        val relaunched = book()
        settle()
        assertEquals(listOf("renamed"), relaunched.rules.value.map { it.name })
    }

    @Test
    fun aRespondRuleBecomesAnOutcomeWithItsHeadersAndABase64Body() {
        val rule = rule(
            MockMatchType.CONTAINS, "x",
            action = MockRule.Action.Respond(
                201,
                listOf(MockHeader("Set-Cookie", "a=1"), MockHeader("Set-Cookie", "b=2")),
                "héllo",
            ),
        ).copy(delayMs = 40)
        val outcome = rule.toOutcome() as MockOutcome.Respond
        assertEquals(201, outcome.code)
        assertEquals(listOf("Set-Cookie" to "a=1", "Set-Cookie" to "b=2"), outcome.headers)
        assertEquals("héllo", String(Base64Codec.decode(outcome.bodyBase64)!!, Charsets.UTF_8))
        assertEquals(40L, outcome.delayMillis)
        assertEquals(rule.id, outcome.ruleId)
        assertEquals(rule.name, outcome.ruleName)
    }

    @Test
    fun aBase64BodyIsPassedAsIs() {
        val rule = rule(
            MockMatchType.CONTAINS, "x",
            action = MockRule.Action.Respond(200, emptyList(), "aGk=", MockBodyEncoding.BASE64),
        )
        assertEquals("aGk=", (rule.toOutcome() as MockOutcome.Respond).bodyBase64)
    }

    @Test
    fun failAndPassthroughKeepTheirDelay() {
        val fail = rule(MockMatchType.CONTAINS, "x", action = MockRule.Action.Fail(FailKind.CUSTOM, "boom")).copy(delayMs = 5)
        assertEquals(MockOutcome.Fail(FailKind.CUSTOM, "boom", 5, fail.id, fail.name), fail.toOutcome())
        val pass = rule(MockMatchType.CONTAINS, "x").copy(delayMs = 250)
        assertEquals(MockOutcome.Passthrough(250, pass.id, pass.name), pass.toOutcome())
    }

    @Test
    fun resolveUsesTheRequestHeaders() {
        val book = book()
        book.upsert(rule(MockMatchType.CONTAINS, "items", headers = listOf(MockCondition("X-Test", "1"))))
        assertNotNull(book.resolve("GET", url, listOf("x-test" to "1")))
        assertNull(book.resolve("GET", url, emptyList()))
        settle()
    }

    @Test
    fun theFailErrorNamesAreTheSpecNames() {
        assertEquals(
            listOf("timeout", "offline", "connectionLost", "cannotConnect", "dnsFailure", "tls", "cancelled", "custom"),
            FailKind.entries.map { it.specName },
        )
        FailKind.entries.forEach { assertEquals(it, FailKind.fromSpecName(it.specName)) }
    }

    @Test
    fun base64CodecRoundTripsAndRejectsGarbage() {
        listOf("", "f", "fo", "foo", "foob", "fooba", "foobar").forEach {
            val encoded = Base64Codec.encode(it.toByteArray())
            assertEquals(it, String(Base64Codec.decode(encoded)!!))
        }
        assertEquals("Zm9v", Base64Codec.encode("foo".toByteArray()))
        assertEquals("Zm8=", Base64Codec.encode("fo".toByteArray()))
        assertNull(Base64Codec.decode("not base64!"))
        assertNull(Base64Codec.decode("abc"))
        assertNull(Base64Codec.decode("=abc"))
    }

    @Test
    fun rulesRoundTripThroughTheirSpecJson() {
        val original = MockRule(
            name = "Full",
            match = MockRule.Match(
                method = "POST",
                url = MockRule.UrlMatch(MockMatchType.REGEX, "/a/\\d+", caseSensitive = true),
                query = listOf(MockCondition("q", "1"), MockCondition("debug")),
                headers = listOf(MockCondition("X-A", "1")),
            ),
            action = MockRule.Action.Respond(
                201,
                listOf(MockHeader("Set-Cookie", "a=1"), MockHeader("Set-Cookie", "b=2")),
                "aGk=",
                MockBodyEncoding.BASE64,
            ),
            delayMs = 40,
        )
        assertEquals(original, MockRule.fromJson(JSONObject(original.toJson().toString())))
    }

    @Test
    fun anImportedRuleDropsHeadersAHttpClientWouldRejectAndKeepsTheRest() {
        val json = """{"id":"0000002a-0000-4000-8000-00000000002a","name":"n","match":{"url":{"type":"contains","value":"x"}},""" +
            """"action":{"type":"respond","status":200,"headers":[{"name":"X-Ok","value":"1"},""" +
            """{"name":"X-Accent","value":"caf\u00e9"},{"name":"X-Line","value":"a\nb"},{"name":"Bad Name","value":"v"}],"body":""}}"""
        val action = MockRule.fromJson(JSONObject(json)).action as MockRule.Action.Respond
        assertEquals(listOf(MockHeader("X-Ok", "1")), action.headers)
    }

    @Test
    fun strictReadingRejectsCoercibleValues() {
        fun parse(json: String) = runCatching { MockRule.fromJson(JSONObject(json)) }.isSuccess
        val ok = """{"id":"0000002a-0000-4000-8000-00000000002a","name":"n","match":{"url":{"type":"contains","value":"x"}},"action":{"type":"respond","status":200,"headers":[],"body":""}}"""
        assertTrue(parse(ok))
        assertFalse("a string status", parse(ok.replace("\"status\":200", "\"status\":\"200\"")))
        assertFalse("status out of range", parse(ok.replace("\"status\":200", "\"status\":99")))
        assertFalse("numeric id", parse(ok.replace("\"0000002a-0000-4000-8000-00000000002a\"", "42")))
        assertFalse("lowercase method", parse(ok.replace("\"match\":{", "\"match\":{\"method\":\"get\",")))
        assertFalse("negative delay", parse(ok.replace("\"name\":\"n\"", "\"name\":\"n\",\"delayMs\":-1")))
    }
}
