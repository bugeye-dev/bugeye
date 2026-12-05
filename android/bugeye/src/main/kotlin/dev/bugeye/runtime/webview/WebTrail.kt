package dev.bugeye.runtime.webview

import android.content.Context
import dev.bugeye.runtime.privacy.Redactor
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import dev.bugeye.webview.WebVisit

/**
 * The last [MAX_SESSIONS] WebViews the app opened, newest first, oldest evicted.
 *
 * Persisted — unlike the network and analytics buffers — so a host that
 * relaunches itself does not throw away exactly the session being investigated. The auth token and
 * payload stay in memory only, and local storage values under sensitive keys are masked on disk. The
 * file is small and rewritten whole on a background thread, since a session keeps growing (local
 * storage writes, navigations) after it is first recorded.
 */
internal class WebTrail(context: Context) {

    private val file = File(context.filesDir, FILE_NAME)
    private val lock = Any()
    private val writer = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "bugeye-webview-store").apply { isDaemon = true }
    }

    /** Ids are reassigned on load: the record's own counter restarts with each process. */
    private val idSequence: AtomicLong

    private val _sessions: MutableStateFlow<List<WebVisit>>
    val sessions: StateFlow<List<WebVisit>> get() = _sessions.asStateFlow()

    init {
        val loaded = load()
        val restamped = loaded.mapIndexed { index, record ->
            record.copy(id = (loaded.size - index).toLong())
        }
        idSequence = AtomicLong(loaded.size.toLong())
        _sessions = MutableStateFlow(restamped)
    }

    fun open(incoming: WebVisit) {
        val record = incoming.copy(id = idSequence.incrementAndGet())
        synchronized(lock) {
            _sessions.value = (listOf(record) + _sessions.value).take(MAX_SESSIONS)
        }
        persist()
    }

    /**
     * Attached to the newest session. Assumes one WebView is on screen at a time, and the
     * session is opened at `loadUrl()` — before the page starts and any injection runs — so the
     * newest session is always the one doing the writing. Writes with no session are dropped.
     */
    fun addLocalStorage(key: String, value: String) {
        updateNewest { session ->
            session.copy(
                localStorage = (session.localStorage +
                    WebVisit.LocalStorageEntry(key = key, value = value))
                    .takeLast(MAX_ENTRIES_PER_SESSION)
            )
        }
    }

    fun addNavigation(url: String, phase: WebVisit.Phase) {
        updateNewest { session ->
            // onPageStarted/onPageFinished fire repeatedly for the same URL on some pages; keeping
            // only distinct consecutive entries keeps the trail readable.
            val last = session.navigations.lastOrNull()
            if (last?.url == url && last.phase == phase) {
                session
            } else {
                session.copy(
                    navigations = (session.navigations +
                        WebVisit.Navigation(url = url, phase = phase))
                        .takeLast(MAX_ENTRIES_PER_SESSION)
                )
            }
        }
    }

    fun clear() {
        synchronized(lock) { _sessions.value = emptyList() }
        writer.execute { runCatching { file.delete() } }
    }

    fun findById(id: Long): WebVisit? = _sessions.value.firstOrNull { it.id == id }

    private inline fun updateNewest(transform: (WebVisit) -> WebVisit) {
        val changed = synchronized(lock) {
            val current = _sessions.value
            val newest = current.firstOrNull() ?: return
            val updated = transform(newest)
            if (updated === newest) return
            _sessions.value = listOf(updated) + current.drop(1)
            true
        }
        if (changed) persist()
    }

    private fun persist() {
        val snapshot = _sessions.value
        writer.execute {
            runCatching {
                val array = JSONArray().apply {
                    snapshot.reversed().forEach { put(it.toJson()) }
                }
                file.writeText(array.toString())
            }
        }
    }

    private fun load(): List<WebVisit> = runCatching {
        if (!file.exists()) return emptyList()
        val array = JSONArray(file.readText())
        (0 until array.length())
            .mapNotNull { index ->
                runCatching { array.getJSONObject(index).toSessionRecord() }.getOrNull()
            }
            .reversed()
            .take(MAX_SESSIONS)
    }.getOrDefault(emptyList())

    private fun WebVisit.toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("timestampMillis", timestampMillis)
        put("title", title)
        put("requestedUrl", requestedUrl)
        put("loadedUrl", loadedUrl)
        put("attributes", JSONObject(attributes))
        put(
            "localStorage",
            JSONArray().apply {
                localStorage.forEach { entry ->
                    put(
                        JSONObject().apply {
                            put("key", entry.key)
                            put("value", entry.value.maskedForDisk(entry.key))
                            put("timestampMillis", entry.timestampMillis)
                        }
                    )
                }
            }
        )
        put(
            "navigations",
            JSONArray().apply {
                navigations.forEach { navigation ->
                    put(
                        JSONObject().apply {
                            put("url", navigation.url)
                            put("phase", navigation.phase.name)
                            put("timestampMillis", navigation.timestampMillis)
                        }
                    )
                }
            }
        )
    }

    private fun String.maskedForDisk(key: String): String =
        if (Redactor.isSensitiveKey(key)) Redactor.MASK else Redactor.maskJson(this)

    private fun JSONObject.toSessionRecord(): WebVisit = WebVisit(
        title = optString("title"),
        requestedUrl = optString("requestedUrl"),
        loadedUrl = optString("loadedUrl"),
        attributes = optJSONObject("attributes").toStringMap(),
        localStorage = optJSONArray("localStorage").map { entry ->
            WebVisit.LocalStorageEntry(
                key = entry.optString("key"),
                value = entry.optString("value"),
                timestampMillis = entry.optLong("timestampMillis"),
            )
        },
        navigations = optJSONArray("navigations").map { entry ->
            WebVisit.Navigation(
                url = entry.optString("url"),
                phase = runCatching {
                    WebVisit.Phase.valueOf(entry.getString("phase"))
                }.getOrDefault(WebVisit.Phase.HISTORY),
                timestampMillis = entry.optLong("timestampMillis"),
            )
        },
        id = optLong("id"),
        timestampMillis = optLong("timestampMillis"),
    )

    private fun JSONObject?.toStringMap(): Map<String, String> {
        if (this == null) return emptyMap()
        return keys().asSequence().associateWith { optString(it) }
    }

    private fun <T> JSONArray?.map(transform: (JSONObject) -> T): List<T> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { index ->
            runCatching { transform(getJSONObject(index)) }.getOrNull()
        }
    }

    private companion object {
        const val FILE_NAME = "bugeye_web_trail.json"
        const val MAX_SESSIONS = 20
        const val MAX_ENTRIES_PER_SESSION = 200
    }
}
