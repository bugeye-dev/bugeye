package dev.bugeye.runtime.events

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Bounded in-memory ring buffer of analytics events, newest first. Not persisted: event volume is
 * high and stale events from a previous run are noise rather than evidence.
 */
internal class EventLog(private val capacity: Int = DEFAULT_CAPACITY) {

    private val lock = Any()
    private val entries = ArrayDeque<EventEntry>(capacity)

    private val _events = MutableStateFlow<List<EventEntry>>(emptyList())
    val events: StateFlow<List<EventEntry>> = _events.asStateFlow()

    fun add(incoming: EventEntry) {
        // One runaway property must not grow an entry without bound: each map is held to 64 KiB.
        val event = incoming.copy(
            properties = EventProperties.cap(incoming.properties),
            meta = EventProperties.cap(incoming.meta),
            deliveries = incoming.deliveries.map { it.copy(sentProperties = it.sentProperties?.let(EventProperties::cap)) },
        )
        // Published inside the lock: a snapshot taken earlier must never overwrite a newer one.
        synchronized(lock) {
            entries.addFirst(event)
            while (entries.size > capacity) {
                entries.removeLast()
            }
            _events.value = entries.toList()
        }
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
            _events.value = emptyList()
        }
    }

    fun findById(id: Long): EventEntry? = _events.value.firstOrNull { it.id == id }

    private companion object {
        const val DEFAULT_CAPACITY = 500
    }
}
