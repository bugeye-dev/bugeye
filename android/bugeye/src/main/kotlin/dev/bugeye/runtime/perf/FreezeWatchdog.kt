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
import dev.bugeye.runtime.launcher.BugeyeHostActivity
import dev.bugeye.runtime.launcher.EarlyState
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal class Freeze(val startedAtMillis: Long, val durationMillis: Long, val stack: Array<StackTraceElement>)

/**
 * Pings the main looper from one background thread. A ping still unanswered after [thresholdMs] is a freeze,
 * recorded once the main thread answers again. Only [active] while the app is on screen and Bugeye's own
 * screens are not; a freeze that overlaps a quiet spell is dropped.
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

    /** Bumped each time the watch goes quiet. Written on the main thread only. */
    @Volatile private var quiets = 0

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
        if (!value) quiets++
        active = value
        lock.withLock { changed.signalAll() }
    }

    private fun watch() {
        try {
            while (running) {
                lock.withLock { while (running && !active) changed.await() }
                if (!running) return
                answeredAt = 0L
                val quietsAtSend = quiets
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
                // Bugeye came to the front, or the app left, while the main thread was blocked.
                if (paused || !active || quiets != quietsAtSend) continue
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

        /**
         * Idle in the background, and until the first activity resumes, since launch work is not a freeze.
         * [early] is what the activities did before this ran, so a late install starts with the right count.
         */
        fun install(
            application: Application,
            crashLog: CrashLog,
            early: EarlyState,
            hostFrames: HostFrameRate,
        ): FreezeWatchdog {
            val main = Handler(Looper.getMainLooper())
            val watchdog = FreezeWatchdog(
                mainThread = Looper.getMainLooper().thread,
                postToMain = { main.post(it) },
                onFreeze = { if (!FreezeRecords.isBugeyesOwn(it.stack)) crashLog.record(FreezeRecords.of(it)) },
            )
            val tracker = ForegroundTracker(early.started, early.resumed)
            // The frame rate follows the same rule: only the app's own time in front counts.
            val setActive = { active: Boolean ->
                watchdog.setActive(active)
                hostFrames.setActive(active)
            }
            setActive(tracker.active)
            application.registerActivityLifecycleCallbacks(Foreground(setActive, tracker, main))
            watchdog.start()
            return watchdog
        }
    }

    private class Foreground(
        private val setActive: (Boolean) -> Unit,
        private val tracker: ForegroundTracker,
        private val main: Handler,
    ) : Application.ActivityLifecycleCallbacks {

        override fun onActivityStarted(activity: Activity) = setActive(tracker.onStarted())

        override fun onActivityStopped(activity: Activity) {
            // Sent behind another screen it stops counting; closing, it counts until it is torn down.
            if (activity is BugeyeHostActivity && !activity.isFinishing) tracker.onBugeyeGone(activity)
            setActive(tracker.onStopped())
        }

        override fun onActivityResumed(activity: Activity) {
            if (activity is BugeyeHostActivity) tracker.onBugeyeShown(activity)
            setActive(tracker.onResumed())
        }

        override fun onActivityDestroyed(activity: Activity) {
            // Its views are torn down after this callback, in the same message, so wait for the next one.
            if (activity is BugeyeHostActivity) main.post { setActive(tracker.onBugeyeGone(activity)) }
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    }
}

/**
 * On screen once something has resumed and not everything has stopped since, and no Bugeye screen is in
 * front. Main thread only.
 */
internal class ForegroundTracker(private var started: Int = 0, private var resumedOnce: Boolean = false) {
    private val bugeyeScreens = HashSet<Any>()

    val active: Boolean get() = started > 0 && resumedOnce && bugeyeScreens.isEmpty()

    /** One of Bugeye's own screens came to the front: nothing is the app's until it is gone. */
    fun onBugeyeShown(screen: Any): Boolean {
        bugeyeScreens.add(screen)
        return active
    }

    fun onBugeyeGone(screen: Any): Boolean {
        bugeyeScreens.remove(screen)
        return active
    }

    fun onStarted(): Boolean {
        started++
        return active
    }

    fun onStopped(): Boolean {
        started = maxOf(0, started - 1)
        return active
    }

    fun onResumed(): Boolean {
        resumedOnce = true
        return active
    }
}

internal object FreezeRecords {
    /** Android vitals' "frozen frame" line. Shorter freezes are kept but do not raise the hub badge. */
    const val BADGE_THRESHOLD_MS = 700L

    /** A record with no readable duration counts as serious. */
    fun isShort(record: CrashRecord): Boolean =
        record.details["duration-ms"]?.toLongOrNull()?.let { it < BADGE_THRESHOLD_MS } ?: false

    private val SYSTEM_PREFIXES = listOf(
        "java.", "javax.", "android.", "androidx.", "com.android.", "com.google.android.",
        "dalvik.", "libcore.", "kotlin.", "kotlinx.", "sun.",
    )

    /** Bugeye's own packages. The sample and every host app live elsewhere. */
    private val OWN_PREFIXES = listOf("dev.bugeye.runtime.", "dev.bugeye.okhttp.")
    private val OWN_API_PACKAGES = setOf(
        "dev.bugeye", "dev.bugeye.crashes", "dev.bugeye.events", "dev.bugeye.flags", "dev.bugeye.links",
        "dev.bugeye.mocking", "dev.bugeye.network", "dev.bugeye.startup", "dev.bugeye.webview",
    )

    private fun isSystem(frame: StackTraceElement) = SYSTEM_PREFIXES.any { frame.className.startsWith(it) }

    private fun isOwn(frame: StackTraceElement): Boolean = OWN_PREFIXES.any { frame.className.startsWith(it) } ||
        frame.className.substringBeforeLast('.') in OWN_API_PACKAGES

    /** Work Bugeye did by itself: its code on the main thread's stack and none of the app's. */
    fun isBugeyesOwn(stack: Array<StackTraceElement>): Boolean {
        val app = stack.filterNot(::isSystem)
        return app.isNotEmpty() && app.all(::isOwn)
    }

    /** The first non-system frame, preferring one that is not a compiler-generated lambda. */
    fun topAppFrame(stack: Array<StackTraceElement>): StackTraceElement? {
        val app = stack.filterNot(::isSystem)
        return app.firstOrNull { !isSynthetic(it) } ?: app.firstOrNull()
    }

    private fun isSynthetic(frame: StackTraceElement): Boolean {
        val cls = frame.className
        val method = frame.methodName
        return method.startsWith("lambda") || method.contains("\$lambda") || method.startsWith("access\$") ||
            cls.contains("ComposableSingletons") || cls.contains("\$lambda") ||
            cls.contains("ExternalSyntheticLambda") || LAST_NUMBERED.containsMatchIn(cls)
    }

    /** `MainActivityKt:42` from `ComposableSingletons$MainActivityKt.lambda_1222349417$lambda$3` at line 42. */
    fun describe(frame: StackTraceElement): String {
        val cls = prettyClass(frame.className.substringAfterLast('.')).ifEmpty { "?" }
        val method = prettyMethod(frame.methodName)
        return when {
            method.isNotEmpty() -> "$cls.$method"
            frame.lineNumber > 0 -> "$cls:${frame.lineNumber}"
            else -> cls
        }
    }

    private val LAST_NUMBERED = Regex("[$]\\d+$")
    private val CLASS_NOISE = Regex("[$]([a-z0-9]|[$]ExternalSyntheticLambda).*")
    private val METHOD_NOISE = Regex("[$](lambda|default|\\d+).*")

    private fun prettyClass(raw: String): String = raw.removePrefix("ComposableSingletons$").replace(CLASS_NOISE, "")

    private fun prettyMethod(raw: String): String = if (raw.startsWith("lambda")) "" else raw.replace(METHOD_NOISE, "")

    fun of(freeze: Freeze): CrashRecord {
        val culprit = topAppFrame(freeze.stack)
        val where = culprit?.let(::describe)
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
