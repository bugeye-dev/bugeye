package dev.bugeye.runtime.events

import dev.bugeye.events.EventDelivery
import dev.bugeye.runtime.persist.SpecFile
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** The one mapping from an [EventEntry] to the spec `event` shape; Copy JSON and the session bundle both use it. */
internal object EventJson {

    const val FORMAT = "bugeye/events"

    /**
     * Android ids are counters; the spec wants UUID strings. The counter goes into the first and
     * last groups, so the id is stable and reads like the fixtures (`0000003c-0000-4000-8000-00000000003c`).
     */
    fun id(counter: Long): String =
        String.format(Locale.ROOT, "%08x-0000-4000-8000-%012x", counter and 0xFFFFFFFFL, counter and 0xFFFFFFFFFFFFL)

    /** [entry] as a spec `event` object. */
    fun event(entry: EventEntry, masked: Boolean): JSONObject {
        fun properties(map: Map<String, JsonValue>) = JSONObject().also { out ->
            (if (masked) EventProperties.mask(map) else map).forEach { (key, value) -> out.put(key, value.toJson()) }
        }

        val json = JSONObject()
            .put("id", id(entry.id))
            .put("timestamp", entry.timestampMillis)
            .put("name", entry.name)
            .put("properties", properties(entry.properties))
            .put("source", entry.source)
        entry.category?.let { json.put("category", it) }
        if (entry.meta.isNotEmpty()) json.put("meta", properties(entry.meta))
        if (entry.deliveries.isNotEmpty()) {
            json.put(
                "deliveries",
                JSONArray().also { array ->
                    for (d in entry.deliveries) {
                        val delivery = JSONObject().put("destination", d.destination).put("status", statusName(d.status))
                        d.sentName?.let { delivery.put("sentName", it) }
                        d.sentProperties?.let { delivery.put("sentProperties", properties(it)) }
                        if (d.droppedKeys.isNotEmpty()) delivery.put("droppedKeys", JSONArray(d.droppedKeys))
                        if (d.notes.isNotEmpty()) delivery.put("notes", JSONArray(d.notes))
                        array.put(delivery)
                    }
                },
            )
        }
        return json
    }

    private fun statusName(status: EventDelivery.Status): String = when (status) {
        EventDelivery.Status.SENT -> "sent"
        EventDelivery.Status.SENT_WITH_CHANGES -> "sentWithChanges"
        EventDelivery.Status.NOT_SENT -> "notSent"
    }

    /** The text of an `events.json` document for [entries] (oldest first is the caller's choice). */
    fun document(entries: List<EventEntry>, masked: Boolean): String =
        SpecFile.encodeDocument(FORMAT, JSONObject().put("events", JSONArray().also { array -> entries.forEach { array.put(event(it, masked)) } }))
}

/** [EventJson.event] for this entry. */
internal fun EventEntry.toSpecJson(masked: Boolean = true): JSONObject = EventJson.event(this, masked)
