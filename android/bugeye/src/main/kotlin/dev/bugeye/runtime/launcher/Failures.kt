package dev.bugeye.runtime.launcher

import dev.bugeye.network.HttpExchange
import dev.bugeye.runtime.crashes.CrashKind
import dev.bugeye.runtime.crashes.CrashRecord

/** Where a failure opens in the panel. */
internal sealed interface FailureTarget {
    data class Call(val id: Long) : FailureTarget

    data class Crash(val id: String) : FailureTarget
}

/**
 * One thing that went wrong: a failed call or a crash, as the peek and the badge see it. [code] is a call's
 * status code, or ERR when it threw; anything else has none and shows a glyph, a warning one for a [freeze].
 */
internal data class Failure(
    val key: String,
    val timeMillis: Long,
    val code: String?,
    val line: String,
    val target: FailureTarget,
    val freeze: Boolean = false,
) {
    /** The row as one line, as screen readers and the spec say it. */
    val label: String get() = if (code == null) line else "$code $line"
}

/** What counts as a failure, shared with iOS through the spec: 5xx, a thrown call, a crash or a freeze. */
internal object Failures {

    fun isFailure(exchange: HttpExchange): Boolean =
        !exchange.isMocked && (exchange.error != null || (exchange.responseCode ?: 0) >= 500)

    fun isFailure(record: CrashRecord): Boolean = !record.isSuppressed && when (record.kind) {
        CrashKind.UNCAUGHT, CrashKind.CRASH, CrashKind.HANDLED_ERROR, CrashKind.HANG, CrashKind.ABNORMAL_EXIT -> true
        CrashKind.BREADCRUMB, CrashKind.DIAGNOSTIC -> false
    }

    /** Every failure, newest first. */
    fun all(exchanges: List<HttpExchange>, records: List<CrashRecord>): List<Failure> {
        val calls = exchanges.filter(::isFailure).map {
            Failure(
                "c${it.id}",
                it.startedAtMillis,
                it.responseCode?.toString() ?: "ERR",
                "${it.method} ${it.path}",
                FailureTarget.Call(it.id),
            )
        }
        val crashes = records.filter(::isFailure).map {
            Failure(
                "k${it.id}",
                it.timestampMillis,
                null,
                crashLabel(it),
                FailureTarget.Crash(it.id),
                freeze = it.kind == CrashKind.HANG,
            )
        }
        return (calls + crashes).sortedByDescending { it.timeMillis }
    }

    /** The peek: the last [limit] failures. */
    fun latest(exchanges: List<HttpExchange>, records: List<CrashRecord>, limit: Int = PEEK_COUNT): List<Failure> =
        all(exchanges, records).take(limit)

    private fun crashLabel(record: CrashRecord): String {
        val name = record.type.substringAfterLast('.')
        return when (record.kind) {
            CrashKind.HANG -> "Freeze"
            CrashKind.ABNORMAL_EXIT -> "Abnormal exit"
            CrashKind.HANDLED_ERROR -> "Error: $name"
            else -> "Crash: $name"
        }
    }

    const val PEEK_COUNT = 3
}

/** Counts failures that landed since [sinceMillis] and have not been seen; each is counted once. */
internal class FailureCounter(private val sinceMillis: Long) {
    private val known = HashSet<String>()

    var count: Int = 0
        private set

    /** Feeds the current failures; returns true when the count went up. */
    fun update(failures: List<Failure>): Boolean {
        var added = 0
        for (failure in failures) {
            if (failure.timeMillis >= sinceMillis && known.add(failure.key)) added++
        }
        count += added
        return added > 0
    }

    /** The panel is showing them, so they no longer count. */
    fun acknowledge(failures: List<Failure>) {
        failures.forEach { known.add(it.key) }
        count = 0
    }
}
