package dev.bugeye.runtime.network

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import dev.bugeye.network.HttpExchange

/**
 * Bounded in-memory buffer of captured calls, newest first, held to a memory budget: at most
 * [capacity] calls and [byteBudget] characters of captured body text and base64 in total. When either is
 * exceeded the oldest calls go first (the newest call is always kept).
 *
 * Deliberately not persisted: traffic history is only useful within a session, and keeping it in
 * memory avoids a Room schema, KSP, and migrations in a debugging tool. Exceptions are the
 * exception to this rule — a crash kills the process, so those are written to disk instead.
 */
internal class TrafficLog(
    private val capacity: Int = DEFAULT_CAPACITY,
    private val byteBudget: Long = DEFAULT_BYTE_BUDGET,
) {

    private val lock = Any()
    private val entries = ArrayDeque<HttpExchange>(capacity)

    private val _exchanges = MutableStateFlow<List<HttpExchange>>(emptyList())
    val exchanges: StateFlow<List<HttpExchange>> = _exchanges.asStateFlow()

    /** Called from OkHttp threads, so mutation is guarded and publication is a snapshot. */
    fun add(exchange: HttpExchange) {
        synchronized(lock) {
            entries.addFirst(exchange)
            evict()
            _exchanges.value = entries.toList()
        }
    }

    /** Replaces the call with [id] by [transform] of it; does nothing if it has aged out. */
    internal fun update(id: Long, transform: (HttpExchange) -> HttpExchange) {
        synchronized(lock) {
            val index = entries.indexOfFirst { it.id == id }
            if (index < 0) return
            entries[index] = transform(entries[index])
            evict()
            _exchanges.value = entries.toList()
        }
    }

    /** Drops the oldest calls until both limits hold. Called with [lock] held. */
    private fun evict() {
        var held = entries.sumOf { it.heldBodyChars() }
        while (entries.size > 1 && (entries.size > capacity || held > byteBudget)) {
            held -= entries.removeLast().heldBodyChars()
        }
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
            _exchanges.value = emptyList()
        }
    }

    fun findById(id: Long): HttpExchange? =
        _exchanges.value.firstOrNull { it.id == id }

    private companion object {
        const val DEFAULT_CAPACITY = 500
        const val DEFAULT_BYTE_BUDGET = 32L * 1024 * 1024
    }
}

/** Characters of body text and base64 this call keeps in memory; truncated bodies count what is kept. */
private fun HttpExchange.heldBodyChars(): Long = requestBody.heldChars() + responseBody.heldChars()

private fun HttpExchange.BodyCapture.heldChars(): Long = when (this) {
    is HttpExchange.BodyCapture.Captured -> content.length.toLong()
    is HttpExchange.BodyCapture.Truncated -> content.length.toLong()
    is HttpExchange.BodyCapture.Incomplete -> content.length.toLong()
    is HttpExchange.BodyCapture.Binary -> base64?.length?.toLong() ?: 0L
    else -> 0L
}
