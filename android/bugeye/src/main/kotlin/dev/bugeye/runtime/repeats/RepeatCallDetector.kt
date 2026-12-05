package dev.bugeye.runtime.repeats

import dev.bugeye.network.HttpExchange

/** Calls this close together suggest a recomposition loop or missing debounce, not polling. */
private const val BURST_WINDOW_MILLIS = 1_000L

internal data class RepeatCallGroup(
    val key: String,
    val method: String,
    val path: String,
    val calls: List<HttpExchange>,
    val isBurst: Boolean,
)

/** Host is ignored so the same request looks alike across environments; different query params (pagination) are not duplicates. */
private fun HttpExchange.duplicateKey(): String =
    "$method ${url.substringAfter(host, missingDelimiterValue = path)}"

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
