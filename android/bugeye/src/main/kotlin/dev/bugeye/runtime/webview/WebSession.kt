package dev.bugeye.runtime.webview

import dev.bugeye.runtime.persist.ReadNotes
import dev.bugeye.runtime.persist.SpecFormatException
import dev.bugeye.runtime.persist.SpecJson
import dev.bugeye.runtime.persist.UnknownContentException
import dev.bugeye.runtime.privacy.Redactor
import org.json.JSONArray
import org.json.JSONObject

internal enum class WebPhase(val specName: String, val label: String) {
    STARTED("started", "started"),
    COMMITTED("committed", "committed"),
    FINISHED("finished", "finished"),
    REDIRECTED("redirected", "redirect"),
    BLOCKED("blocked", "blocked"),
    HISTORY_UPDATED("historyUpdated", "history"),
    OPENED_EXTERNALLY("openedExternally", "opened outside"),
    ;

    companion object {
        fun fromSpecName(name: String): WebPhase? = entries.firstOrNull { it.specName == name }
    }
}

internal enum class StorageOp(val specName: String) {
    SET("set"),
    REMOVE("remove"),
    CLEAR("clear"),
    ;

    companion object {
        fun fromSpecName(name: String): StorageOp? = entries.firstOrNull { it.specName == name }
    }
}

/** The auth token, load payload and loaded URL stay in memory, and [persistable] drops them. */
internal data class WebSession(
    val title: String,
    val requestedUrl: String,
    val loadedUrl: String,
    val attributes: Map<String, String> = emptyMap(),
    val authToken: String = "",
    val payload: String? = null,
    val localStorage: List<StorageWrite> = emptyList(),
    val navigations: List<Navigation> = emptyList(),
    val id: String = SpecJson.newId(),
    val timestampMillis: Long = System.currentTimeMillis(),
) {
    data class StorageWrite(
        val op: StorageOp,
        val key: String?,
        val value: String?,
        val timestampMillis: Long = System.currentTimeMillis(),
    ) {
        val label: String get() = if (op == StorageOp.CLEAR) CLEAR_LABEL else key.orEmpty()

        val text: String get() = value.orEmpty()
    }

    /** The title, else the host, so a URL's path and query never become a heading. */
    val displayTitle: String
        get() = title.ifBlank {
            loadedUrl.substringAfter("://", "").substringBefore('/').substringBefore('?')
                .substringBefore('#').substringAfterLast('@').ifEmpty { "(no title)" }
        }

    data class Navigation(val url: String, val phase: WebPhase, val timestampMillis: Long = System.currentTimeMillis())

    /** Main-frame loads, not callbacks: one plain page load fires several phases. */
    val pageLoads: Int get() = navigations.count { it.phase == WebPhase.STARTED }

    /** Arrival order, except that each load shows committed, history, then finished, whatever order they arrived in. */
    fun navigationsForDisplay(): List<Navigation> {
        val shown = navigations.toMutableList()
        var start = 0
        for (end in 0..shown.size) {
            if (end < shown.size && (shown[end].phase != WebPhase.STARTED || end == start)) continue
            val slots = (start until end).filter { shown[it].phase in SETTLING }
            val sorted = slots.map { shown[it] }.sortedBy { SETTLING.indexOf(it.phase) }
            slots.forEachIndexed { n, slot -> shown[slot] = sorted[n] }
            start = end
        }
        return shown
    }

    /** No token or payload, and URLs, attributes and storage values masked. */
    fun persistable(): WebSession = copy(
        authToken = "",
        payload = null,
        requestedUrl = Redactor.maskUrl(requestedUrl),
        loadedUrl = Redactor.maskUrl(loadedUrl),
        attributes = attributes.mapValues { (key, value) ->
            if (Redactor.isSensitiveName(key)) Redactor.MASK else value
        },
        localStorage = localStorage.map { write ->
            if (write.op == StorageOp.SET && write.value != null) {
                write.copy(value = Redactor.maskStorageValue(write.value, write.key.orEmpty()))
            } else {
                write
            }
        },
        navigations = navigations.map { it.copy(url = Redactor.maskUrl(it.url)) },
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("startedAt", timestampMillis)
        title.takeIf { it.isNotEmpty() }?.let { put("title", it) }
        put("requestedUrl", requestedUrl)
        if (attributes.isNotEmpty()) put("attributes", SpecJson.jsonStringMap(attributes))
        put(
            "navigations",
            JSONArray().also { array ->
                navigations.forEach {
                    array.put(
                        JSONObject().put(
                            "url",
                            it.url,
                        ).put("phase", it.phase.specName).put("timestamp", it.timestampMillis),
                    )
                }
            },
        )
        put(
            "storage",
            JSONArray().also { array ->
                localStorage.forEach { write ->
                    array.put(
                        JSONObject().apply {
                            put("op", write.op.specName)
                            if (write.op != StorageOp.CLEAR) put("key", write.key.orEmpty())
                            if (write.op == StorageOp.SET) write.value?.let { put("value", it) }
                            put("timestamp", write.timestampMillis)
                        },
                    )
                }
            },
        )
    }

    companion object {
        private val SETTLING = listOf(WebPhase.COMMITTED, WebPhase.HISTORY_UPDATED, WebPhase.FINISHED)

        /** The sentinel the public API uses for a cleared storage; shown for a `clear` op. */
        const val CLEAR_LABEL = "localStorage.clear()"

        /** Any bad navigation or storage entry makes the whole visit invalid. */
        private val VISIT_KEYS =
            setOf("id", "startedAt", "title", "requestedUrl", "attributes", "navigations", "storage")
        private val NAVIGATION_KEYS = setOf("phase", "timestamp", "url")
        private val STORAGE_KEYS = setOf("key", "op", "timestamp", "value")

        fun fromJson(json: JSONObject, notes: ReadNotes = ReadNotes()): WebSession {
            SpecJson.checkKeys(json, VISIT_KEYS, notes)
            val requestedUrl = SpecJson.string(json, "requestedUrl")
            val navigations = SpecJson.objects(SpecJson.requiredArray(json, "navigations")).map {
                SpecJson.checkKeys(it, NAVIGATION_KEYS, notes)
                Navigation(
                    url = SpecJson.string(it, "url"),
                    phase =
                        WebPhase.fromSpecName(SpecJson.string(it, "phase"))
                            ?: throw UnknownContentException("unknown phase"),
                    timestampMillis = SpecJson.instant(it, "timestamp"),
                )
            }
            val storage = SpecJson.objects(SpecJson.requiredArray(json, "storage")).map {
                SpecJson.checkKeys(it, STORAGE_KEYS, notes)
                val op =
                    StorageOp.fromSpecName(SpecJson.string(it, "op")) ?: throw UnknownContentException("unknown op")
                val key = SpecJson.optString(it, "key")
                val value = SpecJson.optString(it, "value")
                when (op) {
                    StorageOp.SET -> if (key == null) throw SpecFormatException("set needs a key")

                    StorageOp.REMOVE -> if (key == null ||
                        value != null
                    ) {
                        throw SpecFormatException("remove needs a key and no value")
                    }

                    StorageOp.CLEAR -> if (key != null ||
                        value != null
                    ) {
                        throw SpecFormatException("clear takes no key or value")
                    }
                }
                StorageWrite(op, key, value, SpecJson.instant(it, "timestamp"))
            }
            return WebSession(
                id = SpecJson.id(json, "id"),
                timestampMillis = SpecJson.instant(json, "startedAt"),
                title = SpecJson.optString(json, "title").orEmpty(),
                requestedUrl = requestedUrl,
                loadedUrl = navigations.lastOrNull()?.url ?: requestedUrl,
                attributes = SpecJson.stringMap(json, "attributes"),
                localStorage = storage,
                navigations = navigations,
            )
        }
    }
}
