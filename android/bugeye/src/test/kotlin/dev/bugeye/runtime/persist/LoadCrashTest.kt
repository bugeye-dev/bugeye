package dev.bugeye.runtime.persist

import dev.bugeye.flags.Flag
import dev.bugeye.runtime.crashes.CrashKind
import dev.bugeye.runtime.crashes.CrashLog
import dev.bugeye.runtime.crashes.CrashRecord
import dev.bugeye.runtime.flags.FlagBoard
import dev.bugeye.runtime.mocking.MockBook
import dev.bugeye.runtime.mocking.MockMatchType
import dev.bugeye.runtime.mocking.MockRule
import dev.bugeye.runtime.startup.LaunchStats
import dev.bugeye.runtime.webview.WebTrail
import dev.bugeye.startup.LaunchMetric
import dev.bugeye.startup.LaunchSample
import dev.bugeye.webview.WebVisit
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A load that dies with an Error (out of memory, a stack overflow in a recursive parser) is not a
 * bad file and not an empty one: the store is read-only for the run, so the next edit cannot
 * replace what was never read.
 */
class LoadCrashTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val header = """{"format":"bugeye/flags","version":1,"overrides":{"checkout":true}}"""

    private fun fileOf(name: String, text: String): File = File(folder.root, name).also { it.writeText(text) }

    // ---- SpecFile ----

    private class FailingRead(private val error: Throwable) : FileOps {
        override fun writeTemp(data: ByteArray, temp: File) = LiveFileOps.writeTemp(data, temp)
        override fun replace(temp: File, target: File) = LiveFileOps.replace(temp, target)
        override fun read(file: File): ByteArray = throw error
    }

    @Test
    fun anOutOfMemoryReadMakesTheFileReadOnlyAndLeavesItAlone() {
        val file = fileOf("flags.json", header)
        val spec = SpecFile(file, FlagBoard.FORMAT, FailingRead(OutOfMemoryError("test")))
        assertEquals(SpecFile.DocumentRead.ReadError, spec.readDocument { root, notes -> FlagBoard.parse(root, notes) })
        assertEquals(ReadOnlyReason.READ_ERROR, spec.readOnlyReason)
        assertFalse(spec.writeDocument(FlagBoard.documentOf(emptyMap())))
        assertEquals(header, file.readText())
    }

    @Test
    fun aStackOverflowWhileParsingMakesTheFileReadOnlyAndLeavesItAlone() {
        val file = fileOf("flags.json", header)
        val spec = SpecFile(file, FlagBoard.FORMAT)
        val read = spec.readDocument<Unit> { _, _ -> throw StackOverflowError() }
        assertEquals(SpecFile.DocumentRead.ReadError, read)
        assertEquals(ReadOnlyReason.READ_ERROR, spec.readOnlyReason)
        assertFalse(spec.writeDocument(FlagBoard.documentOf(emptyMap())))
        // Not renamed aside as a corrupt file either.
        assertEquals(listOf("flags.json"), folder.root.list()!!.toList())
        assertEquals(header, file.readText())
    }

    @Test
    fun anErrorWhileReadingLinesMakesTheFileReadOnly() {
        val text = """{"format":"bugeye/crash-log","version":1}""" + "\n"
        val file = fileOf("crashes.jsonl", text)
        val spec = SpecFile(file, CrashLog.FORMAT, FailingRead(StackOverflowError()))
        assertEquals(SpecFile.LinesRead.ReadError, spec.readLines())
        assertFalse(spec.append("{}"))
        assertEquals(text, file.readText())
    }

    @Test
    fun anOrdinaryParseFailureStillSetsTheFileAside() {
        val file = fileOf("flags.json", header)
        val spec = SpecFile(file, FlagBoard.FORMAT)
        assertEquals(SpecFile.DocumentRead.Unreadable, spec.readDocument<Unit> { _, _ -> throw IllegalStateException("bad") })
        assertTrue(folder.root.list()!!.any { it.startsWith("flags.json.unreadable-") })
        assertEquals(null, spec.readOnlyReason)
    }

    // ---- Stores: an Error anywhere in the load, such as the legacy migration step ----

    private val crash = OutOfMemoryError("test")

    @Test
    fun aMockBookWhoseLoadDiesDoesNotOverwriteItsFile() {
        val text = """{"format":"bugeye/mock-rules","version":1,"rules":[]}"""
        val file = fileOf("mock-rules.json", text)
        val book = MockBook(StorageDir { folder.root }, legacyPrefs = { throw crash })
        book.upsert(
            MockRule(
                name = "new", match = MockRule.Match(url = MockRule.UrlMatch(MockMatchType.CONTAINS, "/x")),
                action = MockRule.Action.Passthrough,
            ),
        )
        settle()
        assertEquals(ReadOnlyReason.READ_ERROR, book.readOnlyReason.value)
        assertEquals(text, file.readText())
        assertEquals(1, book.rules.value.size)
    }

    @Test
    fun aFlagBoardWhoseLoadDiesDoesNotOverwriteItsFile() {
        val file = fileOf("flags.json", header)
        val board = FlagBoard(StorageDir { folder.root }, legacyPrefs = { throw crash })
        val flag = Flag(key = "banner", title = "Banner", description = "d", defaultEnabled = false)
        board.register(listOf(flag))
        board.set(flag, true)
        settle()
        assertEquals(ReadOnlyReason.READ_ERROR, board.readOnlyReason.value)
        assertEquals(header, file.readText())
    }

    @Test
    fun aWebTrailWhoseLoadDiesDoesNotOverwriteItsFile() {
        val text = """{"format":"bugeye/web-trail","version":1,"visits":[]}"""
        val file = fileOf("web-trail.json", text)
        val trail = WebTrail(StorageDir { folder.root }, legacyFile = { throw crash }, coalesceMs = 0)
        trail.open(WebVisit(title = "t", requestedUrl = "https://x.test/", loadedUrl = "https://x.test/", authToken = ""))
        settle()
        assertEquals(ReadOnlyReason.READ_ERROR, trail.readOnlyReason.value)
        assertEquals(text, file.readText())
    }

    @Test
    fun aLaunchStatsWhoseLoadDiesDoesNotOverwriteItsFile() {
        val text = """{"format":"bugeye/launch-stats","version":1,"samples":[]}"""
        val file = fileOf("launch-stats.json", text)
        val stats = LaunchStats(StorageDir { folder.root }, legacyFile = { throw crash }, coalesceMs = 0)
        stats.add(LaunchSample(LaunchMetric.COLD_START, 100, 1))
        stats.flush()
        settle()
        assertEquals(ReadOnlyReason.READ_ERROR, stats.readOnlyReason.value)
        assertEquals(text, file.readText())
    }

    @Test
    fun aCrashLogWhoseLoadDiesDoesNotOverwriteItsFile() {
        val text = """{"format":"bugeye/crash-log","version":1}""" + "\n"
        val file = fileOf("crashes.jsonl", text)
        val log = CrashLog(StorageDir { folder.root }, legacyFile = { throw crash })
        log.record(CrashRecord(CrashKind.HANDLED_ERROR, "T", "m", null, "main"))
        settle()
        assertEquals(ReadOnlyReason.READ_ERROR, log.readOnlyReason.value)
        assertEquals(text, file.readText())
    }
}
