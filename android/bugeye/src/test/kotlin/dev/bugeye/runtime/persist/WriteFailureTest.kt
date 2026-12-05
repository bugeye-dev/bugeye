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
import java.io.IOException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A write that fails is said so on the store's notice line, until a write succeeds. */
class WriteFailureTest {

    @get:Rule
    val folder = TemporaryFolder()

    /** A disk that is full until [full] is set to false. */
    private class FlakyDisk : FileOps {
        @Volatile
        var full = true
        override fun writeTemp(data: ByteArray, temp: File) {
            if (full) throw IOException("No space left on device")
            LiveFileOps.writeTemp(data, temp)
        }

        override fun replace(temp: File, target: File) = LiveFileOps.replace(temp, target)
    }

    private val disk = FlakyDisk()
    private val dir get() = StorageDir { folder.root }

    @Test
    fun theNoticeIsTheSpecsWording() {
        assertEquals("Changes could not be saved.", ReadOnlyReason.WRITE_FAILED.notice)
    }

    @Test
    fun aFailedWriteSetsTheNoticeAndASuccessfulOneClearsIt() {
        val spec = SpecFile(File(folder.root, "flags.json"), FlagBoard.FORMAT, disk)
        assertNull(spec.noticeReason)
        assertFalse(spec.writeDocument(FlagBoard.documentOf(emptyMap())))
        assertTrue(spec.writeFailed)
        assertEquals(ReadOnlyReason.WRITE_FAILED, spec.noticeReason)
        // It is not read-only: the next change tries again.
        assertNull(spec.readOnlyReason)

        disk.full = false
        assertTrue(spec.writeDocument(FlagBoard.documentOf(emptyMap())))
        assertFalse(spec.writeFailed)
        assertNull(spec.noticeReason)
    }

    @Test
    fun aReadOnlyReasonOutranksAFailedWrite() {
        val file = File(folder.root, "flags.json").apply { writeText("""{"format":"bugeye/flags","version":2,"overrides":{}}""") }
        val spec = SpecFile(file, FlagBoard.FORMAT, disk)
        spec.readDocument { _, _ -> Unit }
        assertFalse(spec.writeDocument(FlagBoard.documentOf(emptyMap())))
        // Refused, not failed: the file is newer, and that is what is said.
        assertFalse(spec.writeFailed)
        assertEquals(ReadOnlyReason.NEWER_VERSION, spec.noticeReason)
    }

    @Test
    fun aFailedAppendIsAFailedWrite() {
        val file = File(folder.root, "crashes.jsonl")
        val spec = SpecFile(file, CrashLog.FORMAT, disk)
        assertFalse(spec.append("{}"))
        assertEquals(ReadOnlyReason.WRITE_FAILED, spec.noticeReason)
        disk.full = false
        assertTrue(spec.append("{}"))
        assertNull(spec.noticeReason)
    }

    @Test
    fun aMockBookShowsTheNoticeAfterAFailedWriteAndClearsItAfterTheNext() {
        val book = MockBook(dir, newFile = { SpecFile(it, MockBook.FORMAT, disk) })
        fun rule(n: Int) = MockRule(
            name = "r$n", match = MockRule.Match(url = MockRule.UrlMatch(MockMatchType.CONTAINS, "/r$n")),
            action = MockRule.Action.Passthrough,
        )
        book.upsert(rule(1))
        settle()
        assertEquals(ReadOnlyReason.WRITE_FAILED, book.readOnlyReason.value)

        disk.full = false
        book.upsert(rule(2))
        settle()
        assertNull(book.readOnlyReason.value)
        assertEquals(2, JSONObject(File(folder.root, "mock-rules.json").readText()).getJSONArray("rules").length())
    }

    @Test
    fun aFlagBoardShowsTheNoticeAfterAFailedWrite() {
        val board = FlagBoard(dir, newFile = { SpecFile(it, FlagBoard.FORMAT, disk) })
        val flag = Flag(key = "a", title = "A", description = "d", defaultEnabled = false)
        board.register(listOf(flag))
        board.set(flag, true)
        settle()
        assertEquals(ReadOnlyReason.WRITE_FAILED, board.readOnlyReason.value)
        disk.full = false
        board.set(flag, false)
        settle()
        assertNull(board.readOnlyReason.value)
    }

    @Test
    fun aLaunchStatsShowsTheNoticeAfterAFailedWrite() {
        val stats = LaunchStats(dir, newFile = { SpecFile(it, LaunchStats.FORMAT, disk) }, coalesceMs = 0)
        stats.add(LaunchSample(LaunchMetric.COLD_START, 100, 1))
        settle()
        assertEquals(ReadOnlyReason.WRITE_FAILED, stats.readOnlyReason.value)
        disk.full = false
        stats.add(LaunchSample(LaunchMetric.COLD_START, 90, 2))
        settle()
        assertNull(stats.readOnlyReason.value)
    }

    @Test
    fun aWebTrailShowsTheNoticeAfterAFailedWrite() {
        val trail = WebTrail(dir, newFile = { SpecFile(it, WebTrail.FORMAT, disk) }, coalesceMs = 0)
        trail.open(WebVisit(title = "t", requestedUrl = "https://x.test/", loadedUrl = "https://x.test/", authToken = ""))
        settle()
        assertEquals(ReadOnlyReason.WRITE_FAILED, trail.readOnlyReason.value)
        disk.full = false
        trail.addNavigation("https://x.test/next", WebVisit.Phase.STARTED)
        settle()
        assertNull(trail.readOnlyReason.value)
    }

    @Test
    fun aCrashLogShowsTheNoticeAfterAFailedWrite() {
        val log = CrashLog(dir, newFile = { SpecFile(it, CrashLog.FORMAT, disk) })
        log.record(CrashRecord(CrashKind.HANDLED_ERROR, "T", "m", null, "main"))
        settle()
        assertEquals(ReadOnlyReason.WRITE_FAILED, log.readOnlyReason.value)
        disk.full = false
        log.record(CrashRecord(CrashKind.HANDLED_ERROR, "T", "m2", null, "main"))
        settle()
        assertNull(log.readOnlyReason.value)
    }
}
