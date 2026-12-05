package dev.bugeye.runtime.events

import dev.bugeye.events.EventEntry
import dev.bugeye.runtime.persist.SpecFile
import dev.bugeye.runtime.privacy.Redactor
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * The one mapping from an [EventEntry] to the spec `event` shape (`spec/README.md`, "event"). The
 * per-event Copy JSON uses it today; the session exporter and the HAR writer must use it too, so
 * every output of an event is the same JSON.
 *
 * Android properties are strings, so every property value is a JSON string (the spec keeps types
 * when a source has them; this source does not). With `masked`, the value of every property whose
 * *name* is sensitive by the redaction rule is replaced by the mask.
 */
internal object EventJson {

    const val FORMAT = "bugeye/events"
    private const val SOURCE_APP = "app"

    /**
     * Android ids are counters; the spec wants UUID strings. The counter goes into the first and
     * last groups, so the id is stable and reads like the fixtures (`0000003c-0000-4000-8000-00000000003c`).
     */
    fun id(counter: Long): String =
        String.format(Locale.ROOT, "%08x-0000-4000-8000-%012x", counter and 0xFFFFFFFFL, counter and 0xFFFFFFFFFFFFL)

    /** [entry] as a spec `event` object. */
    fun event(entry: EventEntry, masked: Boolean): JSONObject {
        fun properties(map: Map<String, String>) = JSONObject().also { out ->
            map.forEach { (key, value) -> out.put(key, if (masked && Redactor.isSensitiveName(key)) Redactor.MASK else value) }
        }

        val json = JSONObject()
            .put("id", id(entry.id))
            .put("timestamp", entry.timestampMillis)
            .put("name", entry.declaredName)
            .put("properties", properties(entry.declaredProperties))
            .put("source", SOURCE_APP)
        entry.category?.let { json.put("category", it) }

        // No destinations: nothing was delivered, so there is nothing to say about names or properties.
        val destinations = entry.destinations.filter { it.isNotEmpty() }
        if (destinations.isNotEmpty()) {
            val dropped = entry.droppedProperties
            val propertiesChanged = entry.sentProperties != entry.declaredProperties
            val changed = entry.wasRenamed || dropped.isNotEmpty() || propertiesChanged
            json.put(
                "deliveries",
                JSONArray().also { array ->
                    for (destination in destinations) {
                        val delivery = JSONObject().put("destination", destination)
                        delivery.put("status", if (changed) "sentWithChanges" else "sent")
                        if (entry.wasRenamed) delivery.put("sentName", entry.sentName)
                        if (propertiesChanged) delivery.put("sentProperties", properties(entry.sentProperties))
                        if (dropped.isNotEmpty()) delivery.put("droppedKeys", JSONArray(dropped))
                        array.put(delivery)
                    }
                },
            )
        }
        return json
    }

    /** The text of an `events.json` document for [entries] (oldest first is the caller's choice). */
    fun document(entries: List<EventEntry>, masked: Boolean): String =
        SpecFile.encodeDocument(FORMAT, JSONObject().put("events", JSONArray().also { array -> entries.forEach { array.put(event(it, masked)) } }))
}

/** [EventJson.event] for this entry. */
internal fun EventEntry.toSpecJson(masked: Boolean = true): JSONObject = EventJson.event(this, masked)
