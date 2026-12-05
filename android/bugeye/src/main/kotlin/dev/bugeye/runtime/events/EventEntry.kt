package dev.bugeye.runtime.events

import java.util.concurrent.atomic.AtomicLong

/** One captured event, as shown in the Events screen and written to `events.json`. */
internal data class EventEntry(
    val declaredName: String,
    val sentName: String,
    val declaredProperties: Map<String, JsonValue>,
    val sentProperties: Map<String, JsonValue>,
    val destinations: List<String> = emptyList(),
    val category: String? = null,
    val id: Long = nextId(),
    val timestampMillis: Long = System.currentTimeMillis(),
) {
    val droppedProperties: List<String>
        get() = declaredProperties.keys.filterNot { sentProperties.containsKey(it) }

    val wasRenamed: Boolean get() = declaredName != sentName

    /** Whether [query] appears in a name, category, destination, property key or stringified value. */
    fun matches(query: String): Boolean {
        fun String.has() = contains(query, ignoreCase = true)
        fun Map<String, JsonValue>.has() = any { (key, value) -> key.has() || value.searchText().has() }
        return declaredName.has() || sentName.has() || category?.has() == true ||
            destinations.any { it.has() } || declaredProperties.has() || sentProperties.has()
    }

    companion object {
        private val ids = AtomicLong()

        fun nextId(): Long = ids.incrementAndGet()

        fun plain(name: String, properties: Map<String, Any?>, destinations: List<String> = emptyList(), category: String? = null): EventEntry {
            val values = EventValues.properties(properties)
            return EventEntry(name, name, values, values, destinations, category)
        }
    }
}
