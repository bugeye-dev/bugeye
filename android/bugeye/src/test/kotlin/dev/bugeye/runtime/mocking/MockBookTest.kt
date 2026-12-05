package dev.bugeye.runtime.mocking

import dev.bugeye.runtime.persist.BugeyeStorage
import dev.bugeye.runtime.persist.ReadOnlyReason
import dev.bugeye.runtime.persist.StorageDir
import dev.bugeye.runtime.persist.blockStorage
import dev.bugeye.runtime.persist.waitUntil
import dev.bugeye.runtime.persist.settle
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The mock store: ordering of edits against the load, what it does not understand, and matching details. */
class MockBookTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val blockers = mutableListOf<CountDownLatch>()

    @After
    fun releaseBlockedStorage() = blockers.forEach { it.countDown() }

    private val file get() = File(folder.root, "mock-rules.json")
    private fun book() = MockBook(StorageDir { folder.root })

    private fun id(n: Int) = "0000000$n-0000-4000-8000-00000000000$n"
    private fun ruleJson(n: Int, url: String = "/r$n", extra: String = "", action: String = """{"type":"passthrough"}""") =
        """{"id":"${id(n)}","name":"r$n","match":{"url":{"type":"contains","value":"$url"}},"action":$action$extra}"""

    private fun writeRules(vararg rules: String, root: String = "") =
        file.writeText("""{"format":"bugeye/mock-rules","version":1$root,"rules":[${rules.joinToString(",")}]}""")

    private fun newRule(n: Int) = MockRule(
        id = id(n), name = "r$n",
        match = MockRule.Match(url = MockRule.UrlMatch(MockMatchType.CONTAINS, "/r$n")),
        action = MockRule.Action.Passthrough,
    )

    private fun idsOnDisk() = JSONObject(file.readText()).getJSONArray("rules").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("id") } }

    // ---- Edits after load ----

    @Test
    fun anEditMadeWhileTheExecutorIsBlockedKeepsBothTheOldAndTheNewRules() {
        writeRules(ruleJson(1), ruleJson(2))
        val release = blockStorage(blockers)
        val book = book()

        // The load is queued behind the blocked executor: nothing is loaded for well over the 1 s read gate.
        book.upsert(newRule(3))
        // Waits out the bounded read gate (the load is still queued), which is what "older than the gate" means.
        book.firstMatch("GET", "https://x.test/none")
        assertEquals("the edit is visible at once", listOf(id(3)), book.rules.value.map { it.id })
        assertEquals("nothing may be written yet", listOf(id(1), id(2)), idsOnDisk())

        release.countDown()
        settle()
        assertEquals(listOf(id(1), id(2), id(3)), book.rules.value.map { it.id })
        assertEquals(listOf(id(1), id(2), id(3)), idsOnDisk())
    }

    @Test
    fun editsBeforeTheLoadReplayInOrderOverWhatWasOnDisk() {
        writeRules(ruleJson(1), ruleJson(2))
        val release = blockStorage(blockers)
        val book = book()
        book.delete(id(1))
        book.setEnabled(id(2), false)
        book.upsert(newRule(3))
        release.countDown()
        settle()
        assertEquals(listOf(id(2), id(3)), book.rules.value.map { it.id })
        assertFalse(book.findById(id(2))!!.enabled)
        assertEquals(listOf(id(2), id(3)), idsOnDisk())
    }

    @Test
    fun readsGiveUpWaitingButNeverWriteAPartialFile() {
        writeRules(ruleJson(1))
        val release = blockStorage(blockers)
        val book = book()
        // Returns although the load never finished: the gate is bounded.
        assertNull(book.firstMatch("GET", "https://x.test/r1"))
        release.countDown()
        settle()
        assertEquals(listOf(id(1)), idsOnDisk())
        assertEquals(id(1), book.firstMatch("GET", "https://x.test/r1")?.id)
    }

    // ---- Not understood ----

    @Test
    fun aRuleWithAnUnknownActionTypeSurvivesBecauseTheStoreIsReadOnly() {
        writeRules(ruleJson(1), ruleJson(2, action = """{"type":"record","target":"x"}"""))
        val before = file.readText()
        val book = book()
        settle()
        assertEquals(listOf(id(1)), book.rules.value.map { it.id })
        assertEquals(ReadOnlyReason.UNKNOWN_CONTENT, book.readOnlyReason.value)

        book.upsert(newRule(3))
        settle()
        assertEquals("the edit works for this run", listOf(id(1), id(3)), book.rules.value.map { it.id })
        assertEquals("the file is untouched", before, file.readText())
    }

    @Test
    fun aRuleWithAnUnknownKeyIsUsedButTheFileIsNeverRewritten() {
        writeRules(ruleJson(1, extra = ""","description":"from a newer build""""), root = ""","note":1""")
        val before = file.readText()
        val book = book()
        settle()
        assertEquals(listOf(id(1)), book.rules.value.map { it.id })
        assertEquals(ReadOnlyReason.UNKNOWN_CONTENT, book.readOnlyReason.value)
        book.setEnabled(id(1), false)
        book.delete(id(1))
        settle()
        assertEquals(before, file.readText())
    }

    @Test
    fun aDeletedRuleComesBackAtTheSamePosition() {
        writeRules(ruleJson(1), ruleJson(2), ruleJson(3))
        val book = book()
        settle()
        val deleted = book.delete(id(2))!!
        assertEquals(listOf(id(1), id(3)), book.rules.value.map { it.id })
        assertNull(book.delete(id(2)))
        book.restore(deleted)
        assertEquals(listOf(id(1), id(2), id(3)), book.rules.value.map { it.id })
        // Restoring twice never duplicates, and a shorter list puts it last.
        book.restore(deleted)
        assertEquals(3, book.rules.value.size)
        val last = book.delete(id(3))!!
        book.delete(id(1))
        book.restore(last)
        assertEquals(listOf(id(2), id(3)), book.rules.value.map { it.id })
        settle()
        assertEquals(listOf(id(2), id(3)), idsOnDisk())
    }

    @Test
    fun aCorruptRuleIsStillSkippedAndDroppedOnTheNextWrite() {
        writeRules(ruleJson(1), """{"id":"${id(2)}","name":"broken"}""")
        val book = book()
        settle()
        assertEquals(listOf(id(1)), book.rules.value.map { it.id })
        assertNull(book.readOnlyReason.value)
        book.upsert(newRule(3))
        settle()
        assertEquals(listOf(id(1), id(3)), idsOnDisk())
    }

    // ---- Reading details ----

    @Test
    fun delayMsIsClampedToSixtySecondsOnRead() {
        writeRules(ruleJson(1, extra = ""","delayMs":9000000000000000"""), ruleJson(2, extra = ""","delayMs":1500"""))
        val book = book()
        settle()
        assertEquals(listOf(60_000L, 1_500L), book.rules.value.map { it.delayMs })
    }

    @Test
    fun invalidBase64InABase64BodyIsABadRecord() {
        val bad = """{"type":"respond","status":200,"headers":[],"body":"not base64!","bodyEncoding":"base64"}"""
        val good = """{"type":"respond","status":200,"headers":[],"body":"aGk=","bodyEncoding":"base64"}"""
        writeRules(ruleJson(1, action = bad), ruleJson(2, action = good))
        val book = book()
        settle()
        assertEquals(listOf(id(2)), book.rules.value.map { it.id })
        assertNull("a bad record is corruption, not newer content", book.readOnlyReason.value)
    }

    @Test
    fun theEditorClampsTheDelayAndRefusesInvalidBase64() {
        val draft = MockEditorDraft(pattern = "/x", delay = "999999")
        assertEquals(60_000L, draft.toRule("id", true)!!.delayMs)
        val bad = draft.copy(bodyEncoding = MockBodyEncoding.BASE64, body = "***")
        assertFalse(bad.isValid)
        assertNull(bad.toRule("id", true))
    }

    // ---- Matching ----

    private fun headerRule(value: String?) = newRule(1).copy(
        match = MockRule.Match(
            url = MockRule.UrlMatch(MockMatchType.CONTAINS, "/r1"),
            headers = listOf(MockCondition("X-Flag", value)),
        ),
    )

    @Test
    fun anEmptyHeaderConditionValueMeansPresentAndEmpty() {
        val rule = headerRule("")
        assertTrue(rule.matches("GET", "https://x.test/r1", listOf("x-flag" to "")))
        assertFalse("a header with a value", rule.matches("GET", "https://x.test/r1", listOf("X-Flag" to "1")))
        assertFalse("no such header", rule.matches("GET", "https://x.test/r1", emptyList()))
        // Absent value is "any value", present or empty.
        val any = headerRule(null)
        assertTrue(any.matches("GET", "https://x.test/r1", listOf("X-Flag" to "")))
        assertTrue(any.matches("GET", "https://x.test/r1", listOf("X-Flag" to "1")))
        assertFalse(any.matches("GET", "https://x.test/r1", emptyList()))
    }

    @Test
    fun aQuestionMarkInTheFragmentIsNotAQuery() {
        assertEquals(emptyList<Pair<String, String>>(), MockRule.queryItems("https://x.test/#/a?b=1"))
        assertEquals(listOf("a" to "1"), MockRule.queryItems("https://x.test/p?a=1#/x?b=2"))
        val rule = newRule(1).copy(
            match = MockRule.Match(
                url = MockRule.UrlMatch(MockMatchType.CONTAINS, "/r1"),
                query = listOf(MockCondition("b", "1")),
            ),
        )
        assertFalse(rule.matches("GET", "https://x.test/r1#/a?b=1"))
        assertTrue(rule.matches("GET", "https://x.test/r1?b=1#frag"))
    }

    @Test
    fun matchingTakesNoLockSoManyThreadsMatchWhileRulesChange() {
        writeRules(ruleJson(1))
        val book = book()
        settle()
        val regex = newRule(2).copy(match = MockRule.Match(url = MockRule.UrlMatch(MockMatchType.REGEX, "/r[0-9]+$")))
        book.upsert(regex)
        val hits = AtomicInteger()
        val failures = AtomicInteger()
        val threads = (1..6).map {
            Thread {
                try {
                    repeat(2_000) { if (book.firstMatch("GET", "https://x.test/r2") != null) hits.incrementAndGet() }
                } catch (_: Throwable) {
                    failures.incrementAndGet()
                }
            }.also { it.start() }
        }
        repeat(50) { book.setEnabled(id(1), it % 2 == 0) }
        threads.forEach { it.join(10_000) }
        assertEquals(0, failures.get())
        assertEquals(12_000, hits.get())
    }

    @Test
    fun resolveStampsTheRuleIdAndNameOnEveryKindOfOutcome() {
        val respond = newRule(1).copy(action = MockRule.Action.Respond(200, emptyList(), "hi"), delayMs = 7)
        val fail = newRule(2).copy(action = MockRule.Action.Fail(dev.bugeye.mocking.FailKind.TIMEOUT, null))
        writeRules(ruleJson(3))
        val book = book()
        settle()
        book.upsert(respond)
        book.upsert(fail)

        val first = book.resolve("GET", "https://x.test/r1")!!
        assertEquals(id(1), first.ruleId)
        assertEquals("r1", first.ruleName)
        assertEquals(dev.bugeye.mocking.MockAction.RESPOND, first.action)
        assertEquals(7L, first.delayMillis)

        val second = book.resolve("GET", "https://x.test/r2")!!
        assertEquals(id(2), second.ruleId)
        assertEquals(dev.bugeye.mocking.MockAction.FAIL, second.action)

        val third = book.resolve("GET", "https://x.test/r3")!!
        assertEquals(id(3), third.ruleId)
        assertEquals("r3", third.ruleName)
        assertEquals(dev.bugeye.mocking.MockAction.PASSTHROUGH, third.action)
    }
}
