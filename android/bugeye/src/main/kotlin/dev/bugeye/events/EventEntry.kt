package dev.bugeye.events

import java.util.concurrent.atomic.AtomicLong

/**
 * One analytics-style event.
 *
 * Hosts that rename events or filter properties before handing them to an SDK can record both
 * sides, so the difference between what was declared and what was sent stays visible. Hosts that
 * do neither only set [declaredName] and [declaredProperties] through `Bugeye.logEvent`.
 */
data class EventEntry(
    /** Event name as written at the call site. */
    val declaredName: String,
    /** Event name actually handed to the SDK. */
    val sentName: String,
    /** Properties as written at the call site. */
    val declaredProperties: Map<String, String>,
    /** Properties actually handed to the SDK. */
    val sentProperties: Map<String, String>,
    /** SDKs or sinks this event was dispatched to. */
    val destinations: List<String> = emptyList(),
    /** Optional grouping label for the event, e.g. its concrete class. */
    val category: String? = null,
    val id: Long = nextId(),
    val timestampMillis: Long = System.currentTimeMillis(),
) {
    /** Declared property keys that did not make it into [sentProperties]. */
    val droppedProperties: List<String>
        get() = declaredProperties.keys.filterNot { sentProperties.containsKey(it) }

    val wasRenamed: Boolean get() = declaredName != sentName

    companion object {
        private val idGenerator = AtomicLong()
        private fun nextId(): Long = idGenerator.incrementAndGet()

        /** Convenience for the common case where nothing is renamed or filtered. */
        fun plain(
            name: String,
            properties: Map<String, Any?>,
            destinations: List<String> = emptyList(),
            category: String? = null,
        ): EventEntry {
            val values = properties.mapValues { it.value.toString() }
            return EventEntry(
                declaredName = name,
                sentName = name,
                declaredProperties = values,
                sentProperties = values,
                destinations = destinations,
                category = category,
            )
        }
    }
}
