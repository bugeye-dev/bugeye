package dev.bugeye.runtime.persist

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Where Bugeye keeps its files, the one thread all disk I/O runs on, and its UI preferences.
 *
 * Every read and write goes through [post]. Results are published to the stores' StateFlows from
 * there. The only synchronous caller is the uncaught-exception handler, through [sync].
 */
internal object BugeyeStorage {

    @Volatile
    private var ioThread: Thread? = null

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "bugeye-storage").apply {
            isDaemon = true
            ioThread = this
        }
    }

    /** True when called from the I/O thread itself. */
    val isOnIoThread: Boolean get() = Thread.currentThread() === ioThread

    /** Queues [work] on the I/O thread. A failure inside it never escapes. */
    fun post(work: () -> Unit) {
        executor.execute {
            try {
                work()
            } catch (_: Throwable) {
                // A store that cannot read or write must never take the host app down.
            }
        }
    }

    /**
     * Runs [work] on the I/O thread and waits up to [timeoutMs], in place when already there. For
     * the crash path, where the process is about to die and the line must be on disk before this
     * returns. Returns null when it timed out or failed.
     */
    fun <T> sync(timeoutMs: Long = SYNC_TIMEOUT_MS, work: () -> T): T? {
        if (isOnIoThread) return work()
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

    /** Waits for everything queued so far. Tests only. */
    fun flush() {
        sync(FLUSH_TIMEOUT_MS) {}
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

/** What a store tells its screen about [ReadOnlyReason]: set from the I/O thread, read anywhere. */
internal class ReadOnlyState {
    private val state = MutableStateFlow<ReadOnlyReason?>(null)

    /** Null while changes are saved. */
    val reason: StateFlow<ReadOnlyReason?> = state.asStateFlow()

    /** I/O thread: copies the file's current state. */
    fun update(file: SpecFile) {
        state.value = file.readOnlyReason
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
