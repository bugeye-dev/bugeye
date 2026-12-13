package dev.bugeye.runtime.flags

import dev.bugeye.flags.Flag
import dev.bugeye.runtime.persist.BugeyeStorage
import dev.bugeye.runtime.persist.ReadOnlyReason
import dev.bugeye.runtime.persist.SpecFile
import dev.bugeye.runtime.persist.StorageDir
import dev.bugeye.runtime.persist.blockStorage
import dev.bugeye.runtime.persist.settle
import dev.bugeye.runtime.persist.waitUntil
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FlagBoardTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val checkout = Flag(key = "checkout", title = "Checkout", summary = "d", defaultEnabled = false)
    private val banner = Flag(key = "banner", title = "Banner", summary = "d", defaultEnabled = true)

    private val blockers = mutableListOf<CountDownLatch>()

    @After
    fun releaseBlockedStorage() = blockers.forEach { it.countDown() }

    private fun board(runOnMain: (Runnable) -> Unit = Runnable::run) =
        FlagBoard(StorageDir { folder.root }, runOnMain = runOnMain)

    @Test
    fun resetDropsTheOverrideAndTellsListeners() {
        val flags = board()
        flags.register(listOf(checkout, banner))
        val seen = mutableListOf<Set<String>>()
        flags.addListener { seen += it }
        flags.set(banner, false)
        flags.reset("banner")
        assertTrue(flags.isEnabled("banner"))
        assertFalse(flags.overrides.value.containsKey("banner"))
        assertEquals(setOf("banner"), seen.last())
        settle()
        assertTrue(JSONObject(File(folder.root, "flags.json").readText()).getJSONObject("overrides").length() == 0)
    }

    @Test
    fun overridesPersistAcrossARelaunch() {
        val first = board()
        first.register(listOf(checkout, banner))
        first.set(checkout, true)
        first.set(banner, false)
        settle()
        val doc = JSONObject(File(folder.root, "flags.json").readText())
        assertEquals("bugeye/flags", doc.getString("format"))
        assertTrue(doc.getJSONObject("overrides").getBoolean("checkout"))
        assertFalse(doc.getJSONObject("overrides").getBoolean("banner"))

        val second = board()
        second.register(listOf(checkout, banner))
        assertTrue(second.isEnabled("checkout"))
        assertFalse(second.isEnabled("banner"))
    }

    @Test
    fun isEnabledBeforeTheLoadCompletesReturnsThePersistedOverride() {
        SpecFile(File(folder.root, "flags.json"), FlagBoard.FORMAT)
            .writeDocument(FlagBoard.documentOf(mapOf("checkout" to true)))

        val release = blockStorage(blockers)
        val board = board()
        board.register(listOf(checkout))

        val answer = AtomicReference<Boolean>()
        val asked = CountDownLatch(1)
        val reader = Thread {
            asked.countDown()
            answer.set(board.isEnabled("checkout"))
        }
        reader.start()
        asked.await()
        waitUntil(message = "the reader to wait on the load gate") {
            reader.state == Thread.State.TIMED_WAITING || reader.state == Thread.State.WAITING
        }
        assertTrue(reader.isAlive)
        release.countDown()
        reader.join(5_000)
        assertEquals(true, answer.get())
    }

    @Test
    fun theGateGivesUpAfterABoundedWaitAndAnswersFromWhatIsLoaded() {
        val release = blockStorage(blockers)
        val board = board()
        board.register(listOf(checkout))
        val enabled = board.isEnabled("checkout")
        release.countDown()
        settle()
        assertFalse(enabled)
    }

    @Test
    fun listenersHearAboutChanges() {
        val board = board()
        board.register(listOf(checkout, banner))
        val heard = mutableListOf<Set<String>>()
        board.addListener { heard += it }
        board.set(checkout, true)
        assertEquals(listOf(setOf("checkout", "banner")), heard)
        settle()
    }

    @Test
    fun aFlagSetByKeyIsEnabledAndHeard() {
        val board = board()
        board.register(listOf(checkout, banner))
        val heard = mutableListOf<Set<String>>()
        board.addListener { heard += it }
        board.set("checkout", true)
        assertTrue(board.isEnabled("checkout"))
        assertEquals(listOf(setOf("checkout", "banner")), heard)
        settle()
    }

    @Test
    fun aNewerFlagsFileIsLeftAlone() {
        val file = File(folder.root, "flags.json")
        file.writeText("""{"format":"bugeye/flags","version":2,"overrides":{"checkout":true}}""")
        val board = board()
        board.register(listOf(checkout))
        board.set(checkout, false)
        settle()
        assertTrue(file.readText().contains("\"version\":2"))
        assertTrue(file.readText().contains("true"))
    }

    @Test
    fun anEditMadeWhileTheExecutorIsBlockedKeepsOldAndNewOverrides() {
        SpecFile(File(folder.root, "flags.json"), FlagBoard.FORMAT)
            .writeDocument(FlagBoard.documentOf(mapOf("checkout" to true, "old" to false)))
        val release = blockStorage(blockers)
        val board = board()
        board.register(listOf(checkout, banner))

        board.set(banner, false)
        board.isEnabled("checkout")
        assertEquals(
            setOf("checkout", "old"),
            JSONObject(
                File(folder.root, "flags.json").readText(),
            ).getJSONObject("overrides").keys().asSequence().toSet(),
        )

        release.countDown()
        settle()
        val saved = JSONObject(File(folder.root, "flags.json").readText()).getJSONObject("overrides")
        assertEquals(setOf("checkout", "old", "banner"), saved.keys().asSequence().toSet())
        assertTrue(saved.getBoolean("checkout"))
        assertFalse(saved.getBoolean("banner"))
        assertEquals(mapOf("checkout" to true, "old" to false, "banner" to false), board.overrides.value)
    }

    @Test
    fun anEditBeatsTheSameKeyOnDisk() {
        SpecFile(
            File(folder.root, "flags.json"),
            FlagBoard.FORMAT,
        ).writeDocument(FlagBoard.documentOf(mapOf("checkout" to true)))
        val release = blockStorage(blockers)
        val board = board()
        board.set(checkout, false)
        release.countDown()
        settle()
        assertEquals(mapOf("checkout" to false), board.overrides.value)
        assertFalse(
            JSONObject(File(folder.root, "flags.json").readText()).getJSONObject("overrides").getBoolean("checkout"),
        )
    }

    @Test
    fun anUnknownKeyMakesTheFlagsReadOnlyButTheOverridesStillApply() {
        val file = File(folder.root, "flags.json")
        file.writeText("""{"format":"bugeye/flags","version":1,"overrides":{"checkout":true},"groups":[]}""")
        val before = file.readText()
        val board = board()
        board.register(listOf(checkout))
        assertTrue(board.isEnabled("checkout"))
        board.set(checkout, false)
        settle()
        assertEquals(ReadOnlyReason.UNKNOWN_CONTENT, board.readOnlyReason.value)
        assertFalse("the change holds for this run", board.isEnabled("checkout"))
        assertEquals(before, file.readText())
    }

    @Test
    fun aNonBooleanOverrideIsSkippedAndTheRestAreKept() {
        val file = File(folder.root, "flags.json")
        file.writeText(
            """{"format":"bugeye/flags","version":1,"overrides":{"checkout":true,"banner":"variant-b","other":false}}""",
        )
        val board = board()
        board.register(listOf(checkout, banner))
        assertTrue(board.isEnabled("checkout"))
        assertTrue("the skipped key falls back to its default", board.isEnabled("banner"))
        assertEquals(null, board.readOnlyReason.value)
        assertFalse(folder.root.listFiles().orEmpty().any { it.name.startsWith("flags.json.unreadable") })

        board.set(checkout, false)
        settle()
        val overrides = JSONObject(file.readText()).getJSONObject("overrides")
        assertFalse(overrides.getBoolean("checkout"))
        assertFalse("dropped on the next write", overrides.has("banner"))
        assertFalse(overrides.getBoolean("other"))
    }

    @Test
    fun aReadErrorMakesTheFlagsReadOnly() {
        val file = File(folder.root, "flags.json")
        file.mkdirs()
        val board = board()
        board.register(listOf(checkout))
        board.set(checkout, true)
        settle()
        assertEquals(ReadOnlyReason.READ_ERROR, board.readOnlyReason.value)
        assertTrue(file.isDirectory)
    }

    @Test
    fun togglingRegisteringAndReadingFromManyThreadsIsConsistent() {
        val flags = (1..20).map { Flag(key = "f$it", title = "t", summary = "d", defaultEnabled = it % 2 == 0) }
        val board = board()
        settle()
        val failures = AtomicInteger()
        val lastHeard = AtomicReference<Set<String>>()
        board.addListener { lastHeard.set(it) }
        val threads = (0 until 4).map { t ->
            Thread {
                try {
                    repeat(300) { i ->
                        val flag = flags[(i + t) % flags.size]
                        board.register(listOf(flag))
                        board.set(flag, (i + t) % 3 == 0)
                        board.isEnabled(flag.key)
                        board.isEnabled(flag)
                    }
                } catch (_: Throwable) {
                    failures.incrementAndGet()
                }
            }.also { it.start() }
        }
        threads.forEach { it.join(20_000) }
        settle()
        assertEquals(0, failures.get())
        val saved = JSONObject(File(folder.root, "flags.json").readText()).getJSONObject("overrides")
        assertEquals(board.overrides.value, saved.keys().asSequence().associateWith { saved.getBoolean(it) })
        assertEquals(20, board.registered.value.size)
    }

    @Test
    fun listenersRunOnTheMainThreadEvenWhenAFlagIsSetFromABackgroundThread() {
        val main = Executors.newSingleThreadExecutor { Thread(it, "fake-main") }
        try {
            val board = board(runOnMain = { main.execute(it) })
            board.register(listOf(checkout, banner))
            val heardOn = AtomicReference<String>()
            val heard = AtomicReference<Set<String>>()
            val done = CountDownLatch(1)
            board.addListener {
                heardOn.set(Thread.currentThread().name)
                heard.set(it)
                done.countDown()
            }
            Thread { board.set(checkout, true) }.apply {
                start()
                join()
            }
            assertTrue(done.await(30, TimeUnit.SECONDS))
            assertEquals("fake-main", heardOn.get())
            assertEquals(setOf("checkout", "banner"), heard.get())
            settle()
        } finally {
            main.shutdown()
        }
    }
}
