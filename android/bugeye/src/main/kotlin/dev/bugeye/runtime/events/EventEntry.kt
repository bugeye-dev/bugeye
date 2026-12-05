package dev.bugeye.runtime.events

import dev.bugeye.events.EventDelivery
import java.util.concurrent.atomic.AtomicLong

/** One captured event, as shown in the Events screen and written to `events.json`. */
internal data class EventEntry(
    val name: String,
    val properties: Map<String, JsonValue> = emptyMap(),
    val source: String = SOURCE_APP,
    val category: String? = null,
    val meta: Map<String, JsonValue> = emptyMap(),
    val deliveries: List<Delivery> = emptyList(),
    val id: Long = nextId(),
    val timestampMillis: Long = System.currentTimeMillis(),
) {

    data class Delivery(
        val destination: String,
        val status: EventDelivery.Status,
        val sentName: String? = null,
        val sentProperties: Map<String, JsonValue>? = null,
        val droppedKeys: List<String> = emptyList(),
        val notes: List<String> = emptyList(),
    )

    val droppedKeys: List<String> get() = deliveries.flatMap { it.droppedKeys }.distinct()

    /** Whether [query] appears in a name, category, source, destination, note, key or stringified value. */
    fun matches(query: String): Boolean {
        fun String.has() = contains(query, ignoreCase = true)
        fun Map<String, JsonValue>.has() = any { (key, value) -> key.has() || value.searchText().has() }
        return name.has() || source.has() || category?.has() == true || properties.has() || meta.has() ||
            deliveries.any { d ->
                d.destination.has() || d.sentName?.has() == true || d.sentProperties?.has() == true || d.notes.any { it.has() }
            }
    }

    companion object {
        const val SOURCE_APP = "app"
        private val ids = AtomicLong()

        fun nextId(): Long = ids.incrementAndGet()

        fun from(
            name: String,
            properties: Map<String, Any?>,
            category: String? = null,
            source: String = SOURCE_APP,
            meta: Map<String, Any?> = emptyMap(),
            deliveries: List<EventDelivery> = emptyList(),
        ) = EventEntry(
            name = name,
            properties = EventValues.properties(properties),
            source = source,
            category = category,
            meta = EventValues.properties(meta),
            deliveries = deliveries.map {
                Delivery(
                    destination = it.destination,
                    status = it.status,
                    sentName = it.sentName,
                    sentProperties = it.sentProperties?.let(EventValues::properties),
                    droppedKeys = it.droppedKeys.toList(),
                    notes = it.notes.toList(),
                )
            },
        )
    }
}
