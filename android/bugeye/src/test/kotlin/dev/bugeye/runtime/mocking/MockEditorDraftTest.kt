package dev.bugeye.runtime.mocking

import dev.bugeye.mocking.FailKind
import dev.bugeye.network.HttpExchange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MockEditorDraftTest {

    private val blank = MockEditorDraft.from(null, null)

    @Test
    fun aNewRuleStartsWithAnExplicitContentTypeHeader() {
        assertEquals(listOf("Content-Type" to "application/json"), blank.responseHeaders.map { it.name to it.value })
        assertEquals(ActionKind.RESPOND, blank.action)
        assertEquals(MockEditorDraft.ANY, blank.method)
    }

    @Test
    fun aDraftSurvivesBeingSavedAndRestored() {
        val draft = blank.copy(
            name = "Login",
            method = "POST",
            urlType = MockMatchType.REGEX,
            pattern = "/v\\d+/login",
            caseSensitive = true,
            query = listOf(PairRow(3, "a", "b")),
            headerConditions = listOf(PairRow(4, "X-Env", "")),
            action = ActionKind.FAIL,
            status = "418",
            failure = FailKind.CUSTOM,
            failureMessage = "boom \"quoted\"",
            delay = "250",
            nextRowKey = 9,
            body = "left out of saved state",
        )
        assertEquals(draft.copy(body = ""), MockEditorDraft.fromSavedState(draft.toSavedState()))
        assertNull(MockEditorDraft.fromSavedState("not json"))
    }

    @Test
    fun aRuleNeedsAUrl() {
        assertFalse(blank.isValid)
        assertNull(blank.toRule("id", true))
        assertTrue(blank.copy(pattern = "/x").isValid)
    }

    @Test
    fun statusDelayAndBase64AreChecked() {
        val ok = blank.copy(pattern = "/x")
        assertFalse(ok.copy(status = "99").isValid)
        assertFalse(ok.copy(status = "abc").isValid)
        assertFalse(ok.copy(delay = "-5").isValid)
        assertFalse(ok.copy(bodyEncoding = MockBodyEncoding.BASE64, body = "***").isValid)
        assertTrue(ok.copy(bodyEncoding = MockBodyEncoding.BASE64, body = "aGk=").isValid)
        assertTrue(ok.copy(status = "x", action = ActionKind.PASSTHROUGH).isValid)
    }

    @Test
    fun anInvalidOrTooLongRegexCannotBeSavedAndSaysWhy() {
        val regex = blank.copy(urlType = MockMatchType.REGEX)
        assertEquals("This pattern is not a valid regular expression", regex.copy(pattern = "([a-z").problem)
        assertEquals("This pattern is not a valid regular expression", regex.copy(pattern = "*abc").problem)
        assertNull(regex.copy(pattern = "/items/\\d+").problem)
        assertEquals("A pattern can be at most 1000 characters", regex.copy(pattern = "a".repeat(1_001)).problem)
        assertNull(regex.copy(pattern = "a".repeat(1_000)).problem)
        assertNull(blank.copy(urlType = MockMatchType.CONTAINS, pattern = "([a-z").problem)
    }

    @Test
    fun aCustomFailureNeedsAMessage() {
        val fail = blank.copy(pattern = "/x", action = ActionKind.FAIL, failure = FailKind.CUSTOM)
        assertFalse(fail.isValid)
        assertTrue(fail.copy(failureMessage = "boom").isValid)
        assertTrue(fail.copy(failure = FailKind.TIMEOUT).isValid)
    }

    @Test
    fun theFormAssemblesTheFullSpecShape() {
        val draft = blank.copy(
            name = " Search ",
            method = "POST",
            urlType = MockMatchType.PREFIX,
            pattern = " https://api.test/search ",
            caseSensitive = true,
            query = listOf(PairRow(1, "q", "shoes"), PairRow(2, "debug", ""), PairRow(3, "", "ignored")),
            headerConditions = listOf(PairRow(4, "X-Test", "1")),
            status = "201",
            responseHeaders = listOf(PairRow(5, "Set-Cookie", "a=1"), PairRow(6, "Set-Cookie", "b=2")),
            body = "{}",
            delay = "40",
        )
        val rule = draft.toRule("0000002a-0000-4000-8000-00000000002a", enabled = false)!!
        assertEquals("Search", rule.name)
        assertFalse(rule.enabled)
        assertEquals("POST", rule.match.method)
        assertEquals(MockRule.UrlMatch(MockMatchType.PREFIX, "https://api.test/search", true), rule.match.url)
        assertEquals(listOf(MockCondition("q", "shoes"), MockCondition("debug", null)), rule.match.query)
        assertEquals(listOf(MockCondition("X-Test", "1")), rule.match.headers)
        assertEquals(
            MockRule.Action.Respond(
                201,
                listOf(MockHeader("Set-Cookie", "a=1"), MockHeader("Set-Cookie", "b=2")),
                "{}",
            ),
            rule.action,
        )
        assertEquals(40L, rule.delayMs)
    }

    private fun call(url: String, method: String = "POST") = HttpExchange(
        id = 1, startedAtMillis = 0, method = method, url = url,
        host = url.substringAfter("://").substringBefore('/').substringBefore('?'),
        path = "/" + url.substringAfter("://").substringAfter('/', "").substringBefore('?').substringBefore('#'),
        requestHeaders = emptyList(), requestBody = HttpExchange.BodyCapture.Absent, responseCode = 201,
        responseMessage = "Created", responseHeaders = listOf("Content-Type" to "application/json"),
        responseBody = HttpExchange.BodyCapture.Captured("{}", 2), durationMillis = 5,
    )

    @Test
    fun mockThisCallOnAPathMatchesTheEndpointByPrefixWhateverItsQuery() {
        val draft = MockEditorDraft.from(null, call("https://api.test/v1/orders?page=2&token=abc#frag"))
        assertEquals(MockMatchType.PREFIX, draft.urlType)
        assertEquals("https://api.test/v1/orders", draft.pattern)
        assertEquals("POST", draft.method)
        val rule = draft.toRule("id", true)!!
        assertTrue(rule.matches("POST", "https://api.test/v1/orders?page=3"))
        assertTrue(rule.matches("POST", "https://api.test/v1/orders/42"))
        assertFalse(rule.matches("POST", "https://api.test/v1/users"))
        assertFalse(rule.matches("POST", "https://other.test/v1/orders"))
        assertFalse(rule.matches("GET", "https://api.test/v1/orders"))
    }

    @Test
    fun mockThisCallOnTheRootNeverMatchesTheWholeHost() {
        for (url in listOf("https://api.test/", "https://api.test", "https://api.test/?op=GetUser")) {
            val draft = MockEditorDraft.from(null, call(url))
            assertEquals(url, MockMatchType.EXACT, draft.urlType)
            assertEquals(url, url, draft.pattern)
            val rule = draft.toRule("id", true)!!
            assertTrue(url, rule.matches("POST", url))
            assertFalse(url, rule.matches("POST", "https://api.test/v1/orders"))
            assertFalse(url, rule.matches("POST", "https://api.test/other"))
        }
    }

    @Test
    fun anyMethodIsStoredAsNoMethod() {
        assertNull(blank.copy(pattern = "/x").toRule("id", true)!!.match.method)
    }

    @Test
    fun editingARuleAndSavingItUnchangedKeepsIt() {
        val original = MockRule(
            id = "0000002a-0000-4000-8000-00000000002a",
            name = "n",
            match = MockRule.Match(
                "GET",
                MockRule.UrlMatch(MockMatchType.REGEX, "/a/\\d+", true),
                listOf(MockCondition("q")),
                listOf(MockCondition("X", "1")),
            ),
            action = MockRule.Action.Fail(FailKind.CUSTOM, "boom"),
            delayMs = 7,
        )
        assertEquals(original, MockEditorDraft.from(original, null).toRule(original.id, true))
        val respond = original.copy(
            action = MockRule.Action.Respond(404, listOf(MockHeader("A", "b")), "aGk=", MockBodyEncoding.BASE64),
        )
        assertEquals(respond, MockEditorDraft.from(respond, null).toRule(respond.id, true))
        val pass = original.copy(action = MockRule.Action.Passthrough)
        assertEquals(pass, MockEditorDraft.from(pass, null).toRule(pass.id, true))
        assertNotNull(MockEditorDraft.from(pass, null).responseHeaders.firstOrNull())
    }

    @Test
    fun summaryReadsMethodUrlAndOutcome() {
        assertNull(blank.summary)
        assertEquals(
            "GET httpbin.org/get → 200",
            blank.copy(method = "GET", pattern = "https://httpbin.org/get").summary,
        )
        assertEquals(
            "ANY /login → fails",
            blank.copy(pattern = "/login", action = ActionKind.FAIL).summary,
        )
    }

    @Test
    fun theStartingContentTypeIsNotACustomHeader() {
        assertFalse(blank.hasCustomResponseHeaders)
        val custom = blank.copy(responseHeaders = blank.responseHeaders + PairRow(9, "X-Test", "1"))
        assertTrue(custom.hasCustomResponseHeaders)
    }

    @Test
    fun aHeaderAHttpClientRejectsIsAnInlineProblem() {
        val ok = blank.copy(pattern = "/x")
        for ((name, value) in listOf("X-A" to "caf\u00e9", "X-A" to "a\nb", "Bad Name" to "v")) {
            val draft = ok.copy(responseHeaders = listOf(PairRow(0, name, value)))
            assertFalse(name + value, draft.isValid)
            assertTrue(draft.problem!!.startsWith("Header"))
        }
        assertTrue(ok.copy(responseHeaders = listOf(PairRow(0, "X-A", "tab\tok"))).isValid)
    }
}
