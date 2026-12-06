package dev.bugeye.runtime.perf

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Debug
import android.os.Handler
import android.os.Looper
import dev.bugeye.runtime.crashes.CrashKind
import dev.bugeye.runtime.crashes.CrashLog
import dev.bugeye.runtime.crashes.CrashRecord
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal class Freeze(val startedAtMillis: Long, val durationMillis: Long, val stack: Array<StackTraceElement>)

/**
 * Pings the main looper from one background thread. A ping still unanswered after [thresholdMs] is a freeze,
 * recorded once the main thread answers again. Only [active] while the app is on screen.
 *
 * The watchdog thread never touches the UI and allocates nothing per ping; do not add work to it.
 */
internal class FreezeWatchdog(
    private val mainThread: Thread,
    private val postToMain: (Runnable) -> Unit,
    private val onFreeze: (Freeze) -> Unit,
    private val thresholdMs: Long = DEFAULT_THRESHOLD_MS,
    private val debuggerAttached: () -> Boolean = { Debug.isDebuggerConnected() || Debug.waitingForDebugger() },
    private val nanoTime: () -> Long = System::nanoTime,
    private val wallClock: () -> Long = System::currentTimeMillis,
) {
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()

    @Volatile private var running = false

    @Volatile private var active = false

    /** Zero until the main thread answers the current ping. */
    @Volatile private var answeredAt = 0L
    private val answer = Runnable {
        answeredAt = nanoTime()
        lock.withLock { changed.signalAll() }
    }
    private var thread: Thread? = null

    @Synchronized
    fun start() {
        if (running) return
        running = true
        thread = Thread(::watch, THREAD_NAME).apply {
            isDaemon = true
            start()
        }
    }

    @Synchronized
    fun stop() {
        running = false
        thread?.interrupt()
        thread = null
    }

    fun setActive(value: Boolean) {
        active = value
        lock.withLock { changed.signalAll() }
    }

    private fun watch() {
        try {
            while (running) {
                lock.withLock { while (running && !active) changed.await() }
                if (!running) return
                answeredAt = 0L
                val sentAt = nanoTime()
                val sentWall = wallClock()
                postToMain(answer)
                Thread.sleep(thresholdMs)
                if (answeredAt != 0L) continue

                val stack = mainThread.stackTrace
                var paused = debuggerAttached()
                lock.withLock { while (running && answeredAt == 0L) changed.await(POLL_MS, TimeUnit.MILLISECONDS) }
                if (answeredAt == 0L) return
                paused = paused || debuggerAttached()
                if (paused) continue
                val duration = (answeredAt - sentAt) / NANOS_PER_MS
                if (duration >= thresholdMs) onFreeze(Freeze(sentWall, duration, stack))
            }
        } catch (_: InterruptedException) {
            // stop()
        }
    }

    companion object {
        /** Same as iOS. */
        const val DEFAULT_THRESHOLD_MS = 250L
        private const val POLL_MS = 50L
        private const val NANOS_PER_MS = 1_000_000L
        private const val THREAD_NAME = "bugeye-freeze-watchdog"

        /** Idle in the background, and until the first activity resumes, since launch work is not a freeze. */
        fun install(application: Application, crashLog: CrashLog): FreezeWatchdog {
            val main = Handler(Looper.getMainLooper())
            val watchdog = FreezeWatchdog(
                mainThread = Looper.getMainLooper().thread,
                postToMain = { main.post(it) },
                onFreeze = { crashLog.record(FreezeRecords.of(it)) },
            )
            application.registerActivityLifecycleCallbacks(Foreground(watchdog))
            watchdog.start()
            return watchdog
        }
    }

    private class Foreground(private val watchdog: FreezeWatchdog) : Application.ActivityLifecycleCallbacks {
        private var started = 0
        private var resumedOnce = false

        private fun update() = watchdog.setActive(started > 0 && resumedOnce)

        override fun onActivityStarted(activity: Activity) {
            started++
            update()
        }

        override fun onActivityStopped(activity: Activity) {
            started = maxOf(0, started - 1)
            update()
        }

        override fun onActivityResumed(activity: Activity) {
            resumedOnce = true
            update()
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }
}

internal object FreezeRecords {
    private val SYSTEM_PREFIXES = listOf(
        "java.", "javax.", "android.", "androidx.", "com.android.", "com.google.android.",
        "dalvik.", "libcore.", "kotlin.", "kotlinx.", "sun.",
    )

    fun of(freeze: Freeze): CrashRecord {
        val culprit = freeze.stack.firstOrNull { frame -> SYSTEM_PREFIXES.none { frame.className.startsWith(it) } }
        val where = culprit?.let { "${it.className.substringAfterLast('.')}.${it.methodName}" }
        return CrashRecord(
            kind = CrashKind.HANG,
            type = where?.let { "Freeze in $it" } ?: "Freeze (main thread in system code)",
            message = "Main thread unresponsive for ${freeze.durationMillis} ms",
            stackTrace = freeze.stack.takeIf { it.isNotEmpty() }?.joinToString("\n") { "\tat $it" },
            threadName = "main",
            details = mapOf(
                "duration-ms" to freeze.durationMillis.toString(),
                "top-app-frame" to (culprit?.toString() ?: "none: the main thread was in system code"),
            ),
            timestampMillis = freeze.startedAtMillis,
        )
    }
}
