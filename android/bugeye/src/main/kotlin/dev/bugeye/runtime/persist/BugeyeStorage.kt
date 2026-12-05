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

/** Two single-thread lanes so bulk writes can't delay the crash log; the crash handler waits on the critical lane. */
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

    val isOnIoThread: Boolean get() = bulk.isCurrent || critical.isCurrent

    fun post(work: () -> Unit) = bulk.post(work)

    fun postDelayed(delayMs: Long, work: () -> Unit) = bulk.postDelayed(delayMs, work)

    fun postCritical(work: () -> Unit) = critical.post(work)

    /** For the crash path: the line must be on disk before this returns. Null on timeout or failure. */
    fun <T> sync(timeoutMs: Long = SYNC_TIMEOUT_MS, work: () -> T): T? = critical.sync(timeoutMs, work)

    fun flush() {
        bulk.sync(FLUSH_TIMEOUT_MS) {}
        critical.sync(FLUSH_TIMEOUT_MS) {}
    }

    /** Never backed up by the system, so no host backup rules are needed. */
    fun directory(context: Context): File = File(context.noBackupFilesDir ?: File(context.cacheDir, "no-backup"), DIRECTORY_NAME)

    fun uiPreferences(context: Context): SharedPreferences =
        context.getSharedPreferences(UI_PREFERENCES, Context.MODE_PRIVATE)

    /** Used where unit tests also reach, as android.util.Log is not available there. */
    fun warn(message: String) {
        try {
            Log.w("Bugeye", message)
        } catch (_: RuntimeException) {
        }
    }

    const val DIRECTORY_NAME = "bugeye"
    const val UI_PREFERENCES = "dev.bugeye.ui"
    private const val SYNC_TIMEOUT_MS = 3_000L
    private const val FLUSH_TIMEOUT_MS = 30_000L
}

/** The write callback reads the store's current memory, never an earlier snapshot. */
internal class WriteCoalescer(private val delayMs: Long, private val write: () -> Unit) {
    private val dirty = AtomicBoolean(false)
    private val scheduled = AtomicBoolean(false)

    fun markDirty() {
        dirty.set(true)
        // No delay and already on the I/O thread: nothing to wait for.
        if (delayMs <= 0 && BugeyeStorage.isOnIoThread) return runIfDirty()
        if (scheduled.compareAndSet(false, true)) {
            if (delayMs <= 0) BugeyeStorage.post(::runScheduled) else BugeyeStorage.postDelayed(delayMs, ::runScheduled)
        }
    }

    fun flush() = BugeyeStorage.post(::runIfDirty)

    fun discard() = dirty.set(false)

    private fun runScheduled() {
        scheduled.set(false)
        runIfDirty()
    }

    private fun runIfDirty() {
        if (dirty.compareAndSet(true, false)) write()
    }
}

internal class ReadOnlyState {
    private val state = MutableStateFlow<ReadOnlyReason?>(null)

    val reason: StateFlow<ReadOnlyReason?> = state.asStateFlow()

    fun update(file: SpecFile) {
        state.value = file.noticeReason
    }
}

/** Only reads wait here; an edit never waits, because edits are replayed over the loaded data. */
internal class LoadGate {
    private val latch = CountDownLatch(1)

    fun open() = latch.countDown()

    /** Returns at once on the I/O thread, since the load can't finish while that thread waits. */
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

/** Lazy, so constructing a store on the main thread never touches the disk. */
internal class StorageDir(private val locate: () -> File) {
    private val directory: File by lazy(locate)

    fun file(name: String): File = File(directory, name)

    constructor(context: Context) : this({ BugeyeStorage.directory(context) })
}
