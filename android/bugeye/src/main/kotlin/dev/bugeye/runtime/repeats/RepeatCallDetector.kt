package dev.bugeye.runtime.repeats

import dev.bugeye.network.HttpExchange

/** Calls to the same endpoint within this many ms of each other — the signature of a recomposition
 * loop or a missing debounce, as opposed to ordinary repeat traffic spread out over a session
 * (polling, retries after user action). */
private const val BURST_WINDOW_MILLIS = 1_000L

internal data class RepeatCallGroup(
    val key: String,
    val method: String,
    val path: String,
    /** Oldest first. */
    val calls: List<HttpExchange>,
    val isBurst: Boolean,
)

/** Method + path + query, ignoring host — the same request fired twice looks the same regardless
 * of environment. Different query params (e.g. pagination) are intentionally not a duplicate. */
private fun HttpExchange.duplicateKey(): String =
    "$method ${url.substringAfter(host, missingDelimiterValue = path)}"

/**
 * Groups these exchanges by [duplicateKey], keeping only endpoints called 2+ times. Burst
 * groups (see [BURST_WINDOW_MILLIS]) sort first as the more actionable signal, then by call count,
 * then by recency.
 */
internal fun List<HttpExchange>.findRepeatGroups(): List<RepeatCallGroup> =
    groupBy { it.duplicateKey() }
        .filterValues { it.size >= 2 }
        .map { (key, calls) ->
            val ordered = calls.sortedBy { it.startedAtMillis }
            RepeatCallGroup(
                key = key,
                method = ordered.first().method,
                path = ordered.first().path,
                calls = ordered,
                isBurst = ordered.hasBurst(),
            )
        }
        .sortedWith(
            compareByDescending<RepeatCallGroup> { it.isBurst }
                .thenByDescending { it.calls.size }
                .thenByDescending { it.calls.last().startedAtMillis }
        )

private fun List<HttpExchange>.hasBurst(): Boolean {
    for (index in 1 until size) {
        if (this[index].startedAtMillis - this[index - 1].startedAtMillis <= BURST_WINDOW_MILLIS) {
            return true
        }
    }
    return false
}
