package dev.bugeye.runtime.webview

import dev.bugeye.runtime.persist.ReadNotes
import dev.bugeye.runtime.persist.SpecFormatException
import dev.bugeye.runtime.persist.SpecJson
import dev.bugeye.runtime.persist.UnknownContentException
import dev.bugeye.runtime.privacy.Redactor
import org.json.JSONArray
import org.json.JSONObject

/** Where in its life a navigation was observed, by the spec's `phase` names. */
internal enum class WebPhase(val specName: String, val label: String) {
    STARTED("started", "started"),
    COMMITTED("committed", "committed"),
    FINISHED("finished", "finished"),
    REDIRECTED("redirected", "redirect"),
    BLOCKED("blocked", "blocked"),
    HISTORY_UPDATED("historyUpdated", "history"),
    OPENED_EXTERNALLY("openedExternally", "opened outside");

    companion object {
        fun fromSpecName(name: String): WebPhase? = entries.firstOrNull { it.specName == name }
    }
}

/** What happened to a storage key, by the spec's `op` names. */
internal enum class StorageOp(val specName: String) {
    SET("set"),
    REMOVE("remove"),
    CLEAR("clear");

    companion object {
        fun fromSpecName(name: String): StorageOp? = entries.firstOrNull { it.specName == name }
    }
}

/**
 * One WebView visit, shaped like a spec v1 `web-trail` visit plus what only lives in memory: the
 * auth token, the load payload and the URL that went into `loadUrl()`. Those three are never
 * written ([persistable] drops them). The id is a UUID string that stays the same across restarts.
 */
internal data class WebSession(
    val title: String,
    /** The URL as the caller passed it, before any extra parameters were appended. */
    val requestedUrl: String,
    /** The URL that actually went into `loadUrl()`; after a restart, the last navigation's URL. */
    val loadedUrl: String,
    val attributes: Map<String, String> = emptyMap(),
    /** In memory only. */
    val authToken: String = "",
    /** In memory only. */
    val payload: String? = null,
    val localStorage: List<StorageWrite> = emptyList(),
    val navigations: List<Navigation> = emptyList(),
    val id: String = SpecJson.newId(),
    val timestampMillis: Long = System.currentTimeMillis(),
) {
    /** One `localStorage` write by the host, in order. */
    data class StorageWrite(
        val op: StorageOp,
        val key: String?,
        val value: String?,
        val timestampMillis: Long = System.currentTimeMillis(),
    ) {
        /** What the lists show for the write: its key, or the call for a clear. */
        val label: String get() = if (op == StorageOp.CLEAR) CLEAR_LABEL else key.orEmpty()

        /** The value, or empty when the write has none. */
        val text: String get() = value.orEmpty()
    }

    /** One page navigation observed while the visit was open. */
    data class Navigation(
        val url: String,
        val phase: WebPhase,
        val timestampMillis: Long = System.currentTimeMillis(),
    )

    /**
     * The visit as it may reach disk or an export: no token, no payload, URLs and attribute and
     * storage values masked by the redaction rule.
     */
    fun persistable(): WebSession = copy(
        authToken = "",
        payload = null,
        requestedUrl = Redactor.maskUrl(requestedUrl),
        loadedUrl = Redactor.maskUrl(loadedUrl),
        attributes = attributes.mapValues { (key, value) -> if (Redactor.isSensitiveName(key)) Redactor.MASK else value },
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
                    array.put(JSONObject().put("url", it.url).put("phase", it.phase.specName).put("timestamp", it.timestampMillis))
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
        /** The sentinel the public API uses for a cleared storage; shown for a `clear` op. */
        const val CLEAR_LABEL = "localStorage.clear()"

        /** Spec v1 visit. Any bad navigation or storage entry makes the whole visit invalid. */
        private val VISIT_KEYS = setOf("id", "startedAt", "title", "requestedUrl", "attributes", "navigations", "storage")
        private val NAVIGATION_KEYS = setOf("phase", "timestamp", "url")
        private val STORAGE_KEYS = setOf("key", "op", "timestamp", "value")

        fun fromJson(json: JSONObject, notes: ReadNotes = ReadNotes()): WebSession {
            SpecJson.checkKeys(json, VISIT_KEYS, notes)
            val requestedUrl = SpecJson.string(json, "requestedUrl")
            val navigations = SpecJson.objects(SpecJson.requiredArray(json, "navigations")).map {
                SpecJson.checkKeys(it, NAVIGATION_KEYS, notes)
                Navigation(
                    url = SpecJson.string(it, "url"),
                    phase = WebPhase.fromSpecName(SpecJson.string(it, "phase")) ?: throw UnknownContentException("unknown phase"),
                    timestampMillis = SpecJson.instant(it, "timestamp"),
                )
            }
            val storage = SpecJson.objects(SpecJson.requiredArray(json, "storage")).map {
                SpecJson.checkKeys(it, STORAGE_KEYS, notes)
                val op = StorageOp.fromSpecName(SpecJson.string(it, "op")) ?: throw UnknownContentException("unknown op")
                val key = SpecJson.optString(it, "key")
                val value = SpecJson.optString(it, "value")
                when (op) {
                    StorageOp.SET -> if (key == null) throw SpecFormatException("set needs a key")
                    StorageOp.REMOVE -> if (key == null || value != null) throw SpecFormatException("remove needs a key and no value")
                    StorageOp.CLEAR -> if (key != null || value != null) throw SpecFormatException("clear takes no key or value")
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
