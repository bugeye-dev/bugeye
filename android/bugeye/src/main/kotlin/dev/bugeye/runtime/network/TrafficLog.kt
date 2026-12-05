package dev.bugeye.runtime.network

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import dev.bugeye.network.HttpExchange

/**
 * Bounded in-memory ring buffer of captured calls, newest first.
 *
 * Deliberately not persisted: traffic history is only useful within a session, and keeping it in
 * memory avoids a Room schema, KSP, and migrations in a debugging tool. Exceptions are the
 * exception to this rule — a crash kills the process, so those are written to disk instead.
 */
internal class TrafficLog(private val capacity: Int = DEFAULT_CAPACITY) {

    private val lock = Any()
    private val entries = ArrayDeque<HttpExchange>(capacity)

    private val _exchanges = MutableStateFlow<List<HttpExchange>>(emptyList())
    val exchanges: StateFlow<List<HttpExchange>> = _exchanges.asStateFlow()

    /** Called from OkHttp threads, so mutation is guarded and publication is a snapshot. */
    fun add(exchange: HttpExchange) {
        synchronized(lock) {
            entries.addFirst(exchange)
            while (entries.size > capacity) {
                entries.removeLast()
            }
            _exchanges.value = entries.toList()
        }
    }

    /** Replaces the call with [id] by [transform] of it; does nothing if it has aged out. */
    internal fun update(id: Long, transform: (HttpExchange) -> HttpExchange) {
        synchronized(lock) {
            val index = entries.indexOfFirst { it.id == id }
            if (index < 0) return
            entries[index] = transform(entries[index])
            _exchanges.value = entries.toList()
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
    }
}
