package dev.bugeye.runtime.network

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import dev.bugeye.network.HttpExchange

/** Memory only on purpose; exceptions are the one thing written to disk, since a crash kills the process. */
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

    internal fun update(id: Long, transform: (HttpExchange) -> HttpExchange) {
        synchronized(lock) {
            val index = entries.indexOfFirst { it.id == id }
            if (index < 0) return
            entries[index] = transform(entries[index])
            evict()
            _exchanges.value = entries.toList()
        }
    }

    /** Call with [lock] held. */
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

private fun HttpExchange.heldBodyChars(): Long = requestBody.heldChars() + responseBody.heldChars()

private fun HttpExchange.BodyCapture.heldChars(): Long = when (this) {
    is HttpExchange.BodyCapture.Captured -> content.length.toLong()
    is HttpExchange.BodyCapture.Truncated -> content.length.toLong()
    is HttpExchange.BodyCapture.Incomplete -> content.length.toLong()
    is HttpExchange.BodyCapture.Binary -> base64?.length?.toLong() ?: 0L
    else -> 0L
}
