package dev.bugeye.crashes

import java.util.concurrent.atomic.AtomicLong

/**
 * A crash, a handled error, or a breadcrumb.
 *
 * Unlike network and event records these are persisted to disk. An uncaught exception kills the
 * process moments after it is recorded, so an in-memory buffer would lose precisely the entry
 * anyone wants to read.
 */
public data class CrashEntry(
    val kind: Kind,
    val type: String,
    val message: String?,
    val stackTrace: String?,
    val threadName: String?,
    /** How the host categorised the throwable, which explains why the app did or did not go down. */
    val outcome: Outcome,
    val id: Long = nextId(),
    val timestampMillis: Long = System.currentTimeMillis(),
) {
    /** How the entry was produced. */
    public enum class Kind { UNCAUGHT, HANDLED, BREADCRUMB }

    /** What became of the process after the throwable. */
    public enum class Outcome {
        /** Swallowed by the host's own handler, so the process stayed alive. */
        SUPPRESSED,

        /** Reached the default handler and brought the process down. */
        FATAL,

        /** Reported explicitly rather than thrown. */
        REPORTED,

        NONE,
    }

    private companion object {
        private val idGenerator = AtomicLong()
        private fun nextId(): Long = idGenerator.incrementAndGet()
    }
}
