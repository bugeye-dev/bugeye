package dev.bugeye.runtime.crashes

import java.util.concurrent.atomic.AtomicLong

internal data class CrashEntry(
    val kind: Kind,
    val type: String,
    val message: String?,
    val stackTrace: String?,
    val threadName: String?,
    val outcome: Outcome,
    val id: Long = nextId(),
    val timestampMillis: Long = System.currentTimeMillis(),
) {
    enum class Kind { UNCAUGHT, HANDLED, BREADCRUMB }

    enum class Outcome {
        /** Swallowed by the host's own handler, so the process stayed alive. */
        SUPPRESSED,

        FATAL,

        REPORTED,

        NONE,
    }

    private companion object {
        private val idGenerator = AtomicLong()
        private fun nextId(): Long = idGenerator.incrementAndGet()
    }
}
