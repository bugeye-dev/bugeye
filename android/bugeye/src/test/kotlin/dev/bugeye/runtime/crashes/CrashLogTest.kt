package dev.bugeye.runtime.crashes

import dev.bugeye.crashes.CrashEntry
import dev.bugeye.runtime.persist.BugeyeStorage
import dev.bugeye.runtime.persist.ReadOnlyReason
import dev.bugeye.runtime.persist.SpecFile
import dev.bugeye.runtime.persist.StorageDir
import dev.bugeye.runtime.persist.settle
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CrashLogTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val file get() = File(folder.root, "crashes.jsonl")
    private fun log() = CrashLog(StorageDir { folder.root })

    private fun record(kind: CrashKind = CrashKind.HANDLED_ERROR, message: String = "m", at: Long = System.currentTimeMillis()) =
        CrashRecord(kind, "T", message, null, "main", timestampMillis = at)

    private val header = """{"format":"bugeye/crash-log","version":1}"""
    private fun line(id: String, at: Long, kind: String = "handledError") =
        """{"id":"$id","timestamp":$at,"kind":"$kind","type":"T","message":"m$at"}"""

    private val id1 = "00000001-0000-4000-8000-000000000001"
    private val id2 = "00000002-0000-4000-8000-000000000002"
    private val id3 = "00000003-0000-4000-8000-000000000003"

    @Test
    fun recordsPersistOldestFirstWithAHeaderAndKeepTheirIds() {
        val log = log()
        val records = (1..3).map { record(at = it.toLong(), message = "m$it") }
        records.forEach { log.record(it) }
        settle()
        val lines = file.readLines()
        assertEquals("bugeye/crash-log", JSONObject(lines[0]).getString("format"))
        assertEquals(listOf("m1", "m2", "m3"), lines.drop(1).map { JSONObject(it).getString("message") })

        val relaunched = log()
        settle()
        assertEquals(records.map { it.id }.reversed(), relaunched.records.value.map { it.id })
        assertEquals(records.map { it.id }.reversed(), log.records.value.map { it.id })
    }

    @Test
    fun aBadLineAndATornLastLineAreSkippedAndTheRestIsKept() {
        file.writeText("$header\n${line(id1, 1)}\nnot json\n{\"id\":\"$id2\",\"timestamp\":2,\"kind\":\"nope\",\"type\":\"T\"}\n${line(id3, 3)}\n{\"id\":\"x\",\"time")
        val log = log()
        settle()
        assertEquals(listOf(id3, id1), log.records.value.map { it.id })
    }

    @Test
    fun aNewRecordAfterATornLastLineStartsItsOwnLine() {
        file.writeText("$header\n${line(id1, 1)}\n{\"id\":\"torn")
        val log = log()
        settle()
        log.record(record(message = "fresh"))
        settle()
        // The bad line was dropped by the rewrite the load asked for.
        val lines = file.readLines()
        assertTrue(lines.all { runCatching { JSONObject(it) }.isSuccess })
        assertEquals(listOf("m1", "fresh"), lines.drop(1).map { JSONObject(it).getString("message") })
    }

    @Test
    fun aNewerFileIsNeverOverwritten() {
        val text = "{\"format\":\"bugeye/crash-log\",\"version\":2}\n${line(id1, 1)}\n"
        file.writeText(text)
        val log = log()
        log.record(record())
        log.clear()
        settle()
        assertEquals(text, file.readText())
        assertTrue(log.records.value.isEmpty())
    }

    @Test
    fun anUnreadableFileIsSetAsideAndTheLogStartsEmpty() {
        file.writeText("no header at all\n")
        val log = log()
        settle()
        assertTrue(log.records.value.isEmpty())
        assertTrue(folder.root.list()!!.any { it.startsWith("crashes.jsonl.unreadable-") })
        log.record(record())
        settle()
        assertEquals(1, file.readLines().size - 1)
    }

    @Test
    fun theLogIsCappedAtTwoHundredAndKeepsTheNewestFatals() {
        val log = log()
        log.record(record(CrashKind.UNCAUGHT, "fatal"))
        repeat(250) { log.record(record(CrashKind.BREADCRUMB, "b$it")) }
        settle()
        assertEquals(200, log.records.value.size)
        assertTrue(log.records.value.any { it.kind == CrashKind.UNCAUGHT })
        val relaunched = log()
        settle()
        assertEquals(200, relaunched.records.value.size)
        assertEquals(201, file.readLines().size)
    }

    @Test
    fun synchronousRecordingIsOnDiskWhenItReturns() {
        val log = log()
        log.add(
            CrashEntry(CrashEntry.Kind.UNCAUGHT, "Boom", "bang", "trace", "main", CrashEntry.Outcome.FATAL),
            synchronous = true,
        )
        // No settle(): the crash path must not depend on anything running after it.
        val saved = JSONObject(file.readLines().last())
        assertEquals("uncaught", saved.getString("kind"))
        assertEquals("Boom", saved.getString("type"))
        assertFalse(saved.has("details"))
    }

    @Test
    fun aSuppressedOutcomeIsStoredAsADetailAndComesBack() {
        val log = log()
        log.add(CrashEntry(CrashEntry.Kind.HANDLED, "E", "m", null, "main", CrashEntry.Outcome.SUPPRESSED))
        settle()
        assertEquals("suppressed", JSONObject(file.readLines().last()).getJSONObject("details").getString("outcome"))
        val relaunched = log()
        settle()
        assertTrue(relaunched.records.value.single().isSuppressed)
    }

    @Test
    fun clearDeletesTheFile() {
        val log = log()
        log.record(record())
        settle()
        assertTrue(file.exists())
        log.clear()
        settle()
        assertFalse(file.exists())
        assertTrue(log.records.value.isEmpty())
    }

    @Test
    fun fatalKindsAreUncaughtCrashAndAbnormalExit() {
        assertEquals(
            setOf(CrashKind.UNCAUGHT, CrashKind.CRASH, CrashKind.ABNORMAL_EXIT),
            CrashKind.entries.filter { it.isFatal }.toSet(),
        )
        assertEquals(
            listOf("uncaught", "crash", "handledError", "breadcrumb", "hang", "abnormalExit", "diagnostic"),
            CrashKind.entries.map { it.specName },
        )
    }

    @Test
    fun aRewriteFailureKeepsTheOldFileAndTheInMemoryView() {
        file.writeText("$header\n${line(id1, 1)}\nnot json\n")
        val failing = object : dev.bugeye.runtime.persist.FileOps {
            override fun writeTemp(data: ByteArray, temp: File) = throw java.io.IOException("full")
            override fun replace(temp: File, target: File) = Unit
        }
        val log = CrashLog(StorageDir { folder.root }, newFile = { SpecFile(it, CrashLog.FORMAT, failing) })
        settle()
        assertEquals(1, log.records.value.size)
        assertTrue(file.readText().contains("not json"))
    }

    // ---- Not understood, critical lane, read errors ----

    private fun unknownKind(id: String, at: Long) =
        """{"id":"$id","timestamp":$at,"kind":"anr","type":"T","message":"from a newer build","region":"eu"}"""

    @Test
    fun aRewriteCopiesKeptLinesByteForByteAndStillDropsCorruptOnes() {
        val future = unknownKind(id2, 2)
        // Unknown key on a known kind, odd spacing: all must come back exactly as written.
        val spaced = """{ "id": "$id1", "timestamp": 1, "kind": "handledError", "type": "T", "extra": [1, 2] }"""
        file.writeText("$header\n$spaced\n$future\nnot json\n${line(id3, 3)}\n")
        val log = log()
        settle()
        // Only what is understood is shown.
        assertEquals(listOf(id3, id1), log.records.value.map { it.id })
        log.record(record(message = "fresh"))
        settle()
        val lines = file.readLines()
        assertEquals(listOf(header, spaced, future, line(id3, 3)), lines.take(4))
        assertEquals("fresh", JSONObject(lines[4]).getString("message"))
        assertEquals(5, lines.size)
    }

    @Test
    fun unknownLinesAgeOutLikeAnyOtherNonFatalWhenTheLogIsFull() {
        val future = unknownKind(id1, 1)
        file.writeText("$header\n$future\n")
        val log = log()
        settle()
        repeat(200) { log.record(record(message = "b$it", at = 10L + it)) }
        settle()
        assertFalse(file.readText().contains("from a newer build"))
        assertEquals(201, file.readLines().size)
    }

    @Test
    fun aCrashWrittenSynchronouslyIsNotDelayedByABacklogOnTheBulkLane() {
        val release = CountDownLatch(1)
        BugeyeStorage.post { release.await(20, TimeUnit.SECONDS) }
        try {
            val log = log()
            val started = System.nanoTime()
            log.add(
                CrashEntry(CrashEntry.Kind.UNCAUGHT, "Boom", "bang", "trace", "main", CrashEntry.Outcome.FATAL),
                synchronous = true,
            )
            val tookMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            assertTrue("took $tookMs ms behind a blocked bulk lane", tookMs < 2_000)
            assertEquals("Boom", JSONObject(file.readLines().last()).getString("type"))
        } finally {
            release.countDown()
        }
    }

    @Test
    fun aReadErrorMakesTheLogReadOnlyAndTheFileIsKept() {
        file.mkdirs()
        val log = log()
        log.record(record())
        settle()
        assertEquals(ReadOnlyReason.READ_ERROR, log.readOnlyReason.value)
        assertTrue(file.isDirectory)
    }

    @Test
    fun aNewerFileShowsTheNewerNotice() {
        file.writeText("{\"format\":\"bugeye/crash-log\",\"version\":2}\n${line(id1, 1)}\n")
        val log = log()
        settle()
        assertEquals(ReadOnlyReason.NEWER_VERSION, log.readOnlyReason.value)
    }
}
