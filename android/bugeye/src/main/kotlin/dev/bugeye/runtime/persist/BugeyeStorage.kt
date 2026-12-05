package dev.bugeye.runtime.persist

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Where Bugeye keeps its files, the threads all disk I/O runs on, and its UI preferences.
 *
 * There are two single-thread lanes, so a backlog of bulk writes cannot delay the crash log:
 *
 * - the bulk lane (`bugeye-storage`): flags, mock rules, web trail, launch stats ([post],
 *   [postDelayed]);
 * - the critical lane (`bugeye-crash`): the crash log only ([postCritical], [sync]). The
 *   uncaught-exception handler waits on it while the process is about to die.
 */
internal object BugeyeStorage {

    private class Lane(name: String) {
        @Volatile
        var thread: Thread? = null

        val executor = ScheduledThreadPoolExecutor(1) { runnable ->
            Thread(runnable, name).apply {
                isDaemon = true
                thread = this
            }
        }.apply { removeOnCancelPolicy = true }

        val isCurrent: Boolean get() = Thread.currentThread() === thread

        fun post(work: () -> Unit) = executor.execute(guarded(work))

        fun postDelayed(delayMs: Long, work: () -> Unit) {
            executor.schedule(guarded(work), delayMs, TimeUnit.MILLISECONDS)
        }

        private fun guarded(work: () -> Unit) = Runnable {
            try {
                work()
            } catch (_: Throwable) {
                // A store that cannot read or write must never take the host app down.
            }
        }

        fun <T> sync(timeoutMs: Long, work: () -> T): T? {
            if (isCurrent) return work()
            return try {
                executor.submit(Callable { work() }).get(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
                null
            } catch (_: ExecutionException) {
                null
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                null
            }
        }
    }

    private val bulk = Lane("bugeye-storage")
    private val critical = Lane("bugeye-crash")

    /** True when called from either I/O thread. */
    val isOnIoThread: Boolean get() = bulk.isCurrent || critical.isCurrent

    /** Queues [work] on the bulk lane. A failure inside it never escapes. */
    fun post(work: () -> Unit) = bulk.post(work)

    /** Queues [work] on the bulk lane after [delayMs]. */
    fun postDelayed(delayMs: Long, work: () -> Unit) = bulk.postDelayed(delayMs, work)

    /** Queues [work] on the critical lane (the crash log). */
    fun postCritical(work: () -> Unit) = critical.post(work)

    /**
     * Runs [work] on the critical lane and waits up to [timeoutMs], in place when already there. For
     * the crash path, where the process is about to die and the line must be on disk before this
     * returns. Returns null when it timed out or failed.
     */
    fun <T> sync(timeoutMs: Long = SYNC_TIMEOUT_MS, work: () -> T): T? = critical.sync(timeoutMs, work)

    /** Waits for everything queued so far on both lanes (not for delayed work). Tests only. */
    fun flush() {
        bulk.sync(FLUSH_TIMEOUT_MS) {}
        critical.sync(FLUSH_TIMEOUT_MS) {}
    }

    /** `noBackupFilesDir/bugeye/`: never backed up by the system, so no host backup rules are needed. */
    fun directory(context: Context): File = File(context.noBackupFilesDir ?: File(context.cacheDir, "no-backup"), DIRECTORY_NAME)

    /** Small UI preferences (bubble position). The only SharedPreferences file Bugeye owns. */
    fun uiPreferences(context: Context): SharedPreferences =
        context.getSharedPreferences(UI_PREFERENCES, Context.MODE_PRIVATE)

    /** Logs from code that unit tests also reach, where `android.util.Log` is not available. */
    fun warn(message: String) {
        try {
            Log.w("Bugeye", message)
        } catch (_: RuntimeException) {
            // Plain JVM tests.
        }
    }

    const val DIRECTORY_NAME = "bugeye"
    const val UI_PREFERENCES = "dev.bugeye.ui"
    private const val SYNC_TIMEOUT_MS = 3_000L
    private const val FLUSH_TIMEOUT_MS = 30_000L
}

/**
 * Turns many "the data changed" calls into few writes. [markDirty] flags the store; one write per
 * [delayMs] window runs on the bulk lane and writes the latest state (the [write] callback reads the
 * store's current memory, never a snapshot taken earlier). With a zero delay the write is queued
 * at once but still collapses queued duplicates. [flush] writes pending changes now, for when the
 * app goes to the background.
 */
internal class WriteCoalescer(private val delayMs: Long, private val write: () -> Unit) {
    private val dirty = AtomicBoolean(false)
    private val scheduled = AtomicBoolean(false)

    /** Any thread. */
    fun markDirty() {
        dirty.set(true)
        // With no delay and already on the I/O thread there is nothing to wait for: write now.
        if (delayMs <= 0 && BugeyeStorage.isOnIoThread) return runIfDirty()
        if (scheduled.compareAndSet(false, true)) {
            if (delayMs <= 0) BugeyeStorage.post(::runScheduled) else BugeyeStorage.postDelayed(delayMs, ::runScheduled)
        }
    }

    /** Any thread: queues a write of pending changes, if there are any. */
    fun flush() = BugeyeStorage.post(::runIfDirty)

    /** I/O thread: forgets pending changes (the store is about to delete its file). */
    fun discard() = dirty.set(false)

    private fun runScheduled() {
        scheduled.set(false)
        runIfDirty()
    }

    private fun runIfDirty() {
        if (dirty.compareAndSet(true, false)) write()
    }
}

/** What a store tells its screen about [ReadOnlyReason]: set from the I/O thread, read anywhere. */
internal class ReadOnlyState {
    private val state = MutableStateFlow<ReadOnlyReason?>(null)

    /** Null while changes are saved. */
    val reason: StateFlow<ReadOnlyReason?> = state.asStateFlow()

    /** I/O thread: copies the file's current state, a failed last write included. */
    fun update(file: SpecFile) {
        state.value = file.noticeReason
    }
}

/**
 * Opens once a store has finished its first load. Readers that cannot work from an empty store
 * (flag values, mock rules matched on a network thread) wait here, bounded, instead of reading
 * the disk themselves. Only reads use it: an edit never waits and never depends on the timeout,
 * because edits are replayed over the loaded data and written after the load.
 */
internal class LoadGate {
    private val latch = CountDownLatch(1)

    fun open() = latch.countDown()

    /**
     * Returns at once when open, or when called on the I/O thread (the load itself can never
     * finish while that thread waits on it).
     */
    fun await(timeoutMs: Long = DEFAULT_TIMEOUT_MS) {
        if (latch.count == 0L || BugeyeStorage.isOnIoThread) return
        try {
            if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                BugeyeStorage.warn("a store was still loading after ${timeoutMs}ms; answering from what is loaded")
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private companion object {
        const val DEFAULT_TIMEOUT_MS = 1_000L
    }
}

/**
 * Where a store's file lives, worked out lazily so that constructing a store on the main thread
 * never touches the disk. Tests pass a temp directory.
 */
internal class StorageDir(private val locate: () -> File) {
    private val directory: File by lazy(locate)

    /** The file [name] inside the directory. Call from the I/O thread. */
    fun file(name: String): File = File(directory, name)

    constructor(context: Context) : this({ BugeyeStorage.directory(context) })
}
