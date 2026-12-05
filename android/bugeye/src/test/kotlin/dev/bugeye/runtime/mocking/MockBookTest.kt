package dev.bugeye.runtime.mocking

import dev.bugeye.runtime.persist.BugeyeStorage
import dev.bugeye.runtime.persist.ReadOnlyReason
import dev.bugeye.runtime.persist.StorageDir
import dev.bugeye.runtime.persist.settle
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONObject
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
        val release = CountDownLatch(1)
        BugeyeStorage.post { release.await(10, TimeUnit.SECONDS) }
        val book = book()

        // The load is queued behind the blocked executor: nothing is loaded for well over the 1 s read gate.
        book.upsert(newRule(3))
        Thread.sleep(1_300)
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
        val release = CountDownLatch(1)
        BugeyeStorage.post { release.await(10, TimeUnit.SECONDS) }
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
        val release = CountDownLatch(1)
        BugeyeStorage.post { release.await(10, TimeUnit.SECONDS) }
        val book = book()
        val started = System.nanoTime()
        assertNull(book.firstMatch("GET", "https://x.test/r1"))
        assertTrue("the read gate is bounded", System.nanoTime() - started < 5_000_000_000L)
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
}
