package dev.bugeye.runtime.perf

import dev.bugeye.runtime.crashes.CrashKind
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FreezeWatchdogTest {

    private val found = CopyOnWriteArrayList<Freeze>()
    private var mainThread: Thread? = null
    private val main = Executors.newSingleThreadExecutor { Thread(it, "fake-main").also { t -> mainThread = t } }
    private var watchdog: FreezeWatchdog? = null

    @After
    fun tearDown() {
        watchdog?.stop()
        main.shutdownNow()
    }

    private fun watchdog(debugger: Boolean = false, active: Boolean = true): FreezeWatchdog {
        main.submit {}.get()
        return FreezeWatchdog(
            mainThread = mainThread!!,
            postToMain = main::execute,
            onFreeze = { found += it },
            thresholdMs = 100,
            debuggerAttached = { debugger },
        ).also {
            watchdog = it
            it.setActive(active)
            it.start()
        }
    }

    private fun blockMainFor(ms: Long) {
        val blocked = CountDownLatch(1)
        main.execute {
            blocked.countDown()
            blockedHere(ms)
        }
        blocked.await()
        Thread.sleep(ms + 300)
    }

    private fun blockedHere(ms: Long) = Thread.sleep(ms)

    @Test
    fun aBlockedMainThreadIsRecordedOnceWithItsDurationAndStack() {
        watchdog()
        blockMainFor(500)
        assertEquals(1, found.size)
        val freeze = found.single()
        assertTrue("duration ${freeze.durationMillis}", freeze.durationMillis in 100..900)
        assertTrue(freeze.stack.any { it.methodName == "blockedHere" })
    }

    @Test
    fun aResponsiveMainThreadRecordsNothing() {
        watchdog()
        Thread.sleep(600)
        assertTrue(found.isEmpty())
    }

    @Test
    fun nothingIsRecordedWhileInactive() {
        watchdog(active = false)
        blockMainFor(400)
        assertTrue(found.isEmpty())
    }

    @Test
    fun nothingIsRecordedWithADebuggerAttached() {
        watchdog(debugger = true)
        blockMainFor(400)
        assertTrue(found.isEmpty())
    }

    @Test
    fun theRecordNamesTheTopAppFrame() {
        val stack = arrayOf(
            StackTraceElement("java.lang.Thread", "sleep", "Thread.java", 1),
            StackTraceElement("com.example.Feed", "load", "Feed.kt", 42),
            StackTraceElement("android.os.Handler", "dispatchMessage", "Handler.java", 2),
        )
        val record = FreezeRecords.of(Freeze(1_000L, 812L, stack))
        assertEquals(CrashKind.HANG, record.kind)
        assertEquals("Freeze in Feed.load", record.type)
        assertEquals("Main thread unresponsive for 812 ms", record.message)
        assertEquals("main", record.threadName)
        assertEquals("812", record.details["duration-ms"])
        assertEquals(1_000L, record.timestampMillis)
        assertTrue(record.stackTrace!!.startsWith("\tat java.lang.Thread.sleep"))
    }

    @Test
    fun aComposeLambdaFrameIsSkippedForABetterAppFrame() {
        val stack = arrayOf(
            StackTraceElement("java.lang.Thread", "sleep", "Thread.java", -2),
            StackTraceElement(
                "com.example.sample.ComposableSingletons\$MainActivityKt",
                "lambda_1222349417\$lambda\$3",
                "MainActivity.kt",
                88,
            ),
            StackTraceElement("com.example.sample.MainActivityKt", "FreezeButton\$lambda\$1", "MainActivity.kt", 60),
            StackTraceElement("com.example.sample.MainActivityKt", "runBusyWork", "MainActivity.kt", 71),
            StackTraceElement("android.os.Handler", "dispatchMessage", "Handler.java", 2),
        )
        assertEquals("runBusyWork", FreezeRecords.topAppFrame(stack)!!.methodName)
        assertEquals("Freeze in MainActivityKt.runBusyWork", FreezeRecords.of(Freeze(0, 800, stack)).type)
    }

    @Test
    fun whenOnlyLambdaFramesRemainTheNameLosesTheCompilerNoise() {
        val stack = arrayOf(
            StackTraceElement(
                "com.example.sample.ComposableSingletons\$MainActivityKt",
                "lambda_1222349417\$lambda\$3",
                "MainActivity.kt",
                88,
            ),
        )
        assertEquals("Freeze in MainActivityKt:88", FreezeRecords.of(Freeze(0, 800, stack)).type)
    }

    @Test
    fun describeDropsSyntheticSuffixes() {
        fun d(cls: String, method: String, line: Int = -1) =
            FreezeRecords.describe(StackTraceElement(cls, method, null, line))
        assertEquals("MainActivityKt.render", d("a.b.MainActivityKt", "render\$lambda\$7"))
        assertEquals("FeedFragment.onClick", d("a.b.FeedFragment\$onViewCreated\$1", "onClick"))
        assertEquals("Row.draw", d("a.b.Row", "draw\$default"))
        assertEquals("Feed.load", d("a.b.Feed", "load"))
        assertEquals("Main:12", d("a.b.ComposableSingletons\$Main", "lambda_55", 12))
        assertEquals("Click", d("a.b.Click\$\$ExternalSyntheticLambda0", "lambda_1"))
    }

    @Test
    fun aFreezeInSystemCodeSaysSo() {
        val stack = arrayOf(StackTraceElement("android.os.MessageQueue", "nativePollOnce", null, -2))
        assertEquals("Freeze (main thread in system code)", FreezeRecords.of(Freeze(0, 300, stack)).type)
    }

    @Test
    fun installedAfterTheFirstActivityResumedItStaysActiveThroughTheToolsActivity() {
        val tracker = ForegroundTracker(started = 1, resumedOnce = true)
        assertTrue(tracker.active)
        assertTrue(tracker.onStarted())
        assertTrue(tracker.onStopped())
        assertFalse(tracker.onStopped())
    }

    @Test
    fun beforeAnyActivityResumesItIsNotActive() {
        val tracker = ForegroundTracker()
        assertFalse(tracker.onStarted())
        assertTrue(tracker.onResumed())
    }
}
