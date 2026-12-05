package dev.bugeye.runtime.webview

import dev.bugeye.webview.NavigationPhase
import android.content.Context
import dev.bugeye.runtime.persist.BugeyeStorage
import dev.bugeye.runtime.persist.FieldCap
import dev.bugeye.runtime.persist.LegacyMigration
import dev.bugeye.runtime.persist.ReadNotes
import dev.bugeye.runtime.persist.ReadOnlyReason
import dev.bugeye.runtime.persist.ReadOnlyState
import dev.bugeye.runtime.persist.SpecFile
import dev.bugeye.runtime.persist.SpecJson
import dev.bugeye.runtime.persist.StorageDir
import dev.bugeye.runtime.persist.WriteCoalescer
import dev.bugeye.runtime.webview.WebVisit
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * The last [MAX_SESSIONS] WebViews the app opened, newest first, oldest evicted
 * (`web-trail.json`, spec `bugeye/web-trail`).
 *
 * Persisted, unlike the network and analytics buffers, so a host that relaunches itself does not
 * throw away exactly the session being investigated. The in-memory sessions update at once; the
 * file is rewritten whole on the I/O thread (a session keeps growing after it is first recorded),
 * at most about once a second however many events arrive, and when the app goes to the background
 * ([flush]). It only ever holds masked data: no auth token, no payload, URLs, attribute values and storage
 * values masked by [dev.bugeye.runtime.privacy.Redactor]. Migrating the legacy file scrubs it the
 * same way, and the legacy file is deleted on every start once the new one exists.
 */
internal class WebTrail(
    private val dir: StorageDir,
    private val legacyFile: (() -> File?)? = null,
    private val newFile: (File) -> SpecFile = { SpecFile(it, FORMAT) },
    coalesceMs: Long = COALESCE_MS,
) {
    constructor(context: Context) : this(
        dir = StorageDir(context),
        legacyFile = { File(context.filesDir, LEGACY_FILE_NAME) },
    )

    private val lock = Any()
    private val file: SpecFile by lazy { newFile(dir.file(FILE_NAME)) }

    private val _sessions = MutableStateFlow<List<WebSession>>(emptyList())

    /** Newest first. */
    val sessions: StateFlow<List<WebSession>> = _sessions.asStateFlow()

    /** On the I/O thread only: the visits as last seen on disk, newest first (masked copies). */
    private var onDisk: List<WebSession> = emptyList()

    private val readOnly = ReadOnlyState()

    /** Why changes are not saved, or null. Shown on the Web screen. */
    val readOnlyReason: StateFlow<ReadOnlyReason?> = readOnly.reason

    private val writer = WriteCoalescer(coalesceMs) { writeNow() }

    init {
        BugeyeStorage.post { load() }
    }

    /** Writes pending changes now (the app is going to the background). Any thread, not blocking. */
    fun flush() = writer.flush()

    fun open(incoming: WebVisit) {
        val session = WebSession(
            title = incoming.title,
            requestedUrl = incoming.requestedUrl,
            loadedUrl = incoming.loadedUrl,
            attributes = incoming.attributes,
            authToken = incoming.authToken,
            payload = incoming.payload,
            localStorage = incoming.localStorage.map { it.toWrite() },
            navigations = incoming.navigations.map { WebSession.Navigation(it.url, it.phase.toSpec(), it.timestampMillis) },
            timestampMillis = incoming.timestampMillis,
        )
        synchronized(lock) { _sessions.value = (listOf(session) + _sessions.value).take(MAX_SESSIONS) }
        writer.markDirty()
    }

    /**
     * Attached to the newest session. Assumes one WebView is on screen at a time, and the
     * session is opened at `loadUrl()` — before the page starts and any injection runs — so the
     * newest session is always the one doing the writing. Writes with no session are dropped.
     */
    fun addLocalStorage(key: String, value: String) {
        val write = if (key == WebVisit.CLEAR_KEY) {
            WebSession.StorageWrite(StorageOp.CLEAR, null, null)
        } else {
            WebSession.StorageWrite(StorageOp.SET, key, FieldCap.truncate(value, FieldCap.STORAGE_VALUE))
        }
        updateNewest { session -> session.copy(localStorage = (session.localStorage + write).takeLast(MAX_ENTRIES_PER_SESSION)) }
    }

    fun addNavigation(url: String, phase: NavigationPhase) {
        val spec = phase.toSpec()
        updateNewest { session ->
            // onPageStarted/onPageFinished fire repeatedly for the same URL on some pages; keeping
            // only distinct consecutive entries keeps the trail readable.
            val last = session.navigations.lastOrNull()
            if (last?.url == url && last.phase == spec) {
                session
            } else {
                session.copy(
                    navigations = (session.navigations + WebSession.Navigation(url, spec)).takeLast(MAX_ENTRIES_PER_SESSION),
                )
            }
        }
    }

    fun clear() {
        synchronized(lock) { _sessions.value = emptyList() }
        BugeyeStorage.post {
            writer.discard()
            onDisk = emptyList()
            file.remove()
            readOnly.update(file)
            // A visit opened after the clear above (but before this job ran) marked the writer dirty,
            // and the discard just forgot it. It is in memory only, so write it.
            if (_sessions.value.isNotEmpty()) writer.markDirty()
        }
    }

    fun findById(id: String): WebSession? = _sessions.value.firstOrNull { it.id == id }

    private inline fun updateNewest(transform: (WebSession) -> WebSession) {
        val changed = synchronized(lock) {
            val current = _sessions.value
            val newest = current.firstOrNull() ?: return
            val updated = transform(newest)
            if (updated === newest) return
            _sessions.value = listOf(updated) + current.drop(1)
            true
        }
        if (changed) writer.markDirty()
    }

    /**
     * Whole-file rewrite on the I/O thread, from the sessions as they are now (not a snapshot taken
     * when the change happened), so a burst of changes is one write. Masking happens here too, so
     * no secret reaches the queue's copy either.
     */
    private fun writeNow() {
        val masked = _sessions.value.map { it.persistable() }
        // Visits still on disk that this process has not seen (a write racing the first load)
        // stay, older than everything in memory.
        val known = masked.mapTo(HashSet()) { it.id }
        onDisk = (masked + onDisk.filter { it.id !in known }).take(MAX_SESSIONS)
        file.writeDocument(documentOf(capped(onDisk.asReversed())))
        readOnly.update(file)
    }

    private fun load() {
        file.guardedLoad {
            legacyFile?.invoke()?.let { LegacyMigration.migrateWebTrail(it, file) }
            val read = file.readDocument { root, notes -> parse(root, notes) }
            if (read is SpecFile.DocumentRead.Loaded) {
                // On disk oldest first; held newest first. Re-masked, in case another writer left something behind.
                val loaded = read.value.map { it.persistable() }.asReversed().take(MAX_SESSIONS)
                onDisk = loaded
                synchronized(lock) {
                    val known = _sessions.value.mapTo(HashSet()) { it.id }
                    _sessions.value = (_sessions.value + loaded.filter { it.id !in known }).take(MAX_SESSIONS)
                }
            }
        }
        readOnly.update(file)
    }

    private fun WebVisit.LocalStorageEntry.toWrite(): WebSession.StorageWrite = if (key == WebVisit.CLEAR_KEY) {
        WebSession.StorageWrite(StorageOp.CLEAR, null, null, timestampMillis)
    } else {
        WebSession.StorageWrite(StorageOp.SET, key, FieldCap.truncate(value, FieldCap.STORAGE_VALUE), timestampMillis)
    }

    companion object {
        const val FORMAT = "bugeye/web-trail"
        const val FILE_NAME = "web-trail.json"
        const val LEGACY_FILE_NAME = "bugeye_web_trail.json"
        const val MAX_SESSIONS = 20
        const val MAX_ENTRIES_PER_SESSION = 200

        /** The file holds at most this much encoded JSON (8 MiB). Only what is persisted is capped. */
        const val MAX_FILE_BYTES = 8 * 1024 * 1024

        private fun encodedBytes(visits: List<WebSession>): Int =
            SpecFile.encodeDocument(FORMAT, documentOf(visits)).toByteArray(Charsets.UTF_8).size

        /**
         * [oldestFirst] cut to fit [limit] bytes of encoded JSON: the oldest visits go first. When the
         * newest visit alone is still over, its oldest storage entries and navigations (by time) go first.
         */
        fun capped(oldestFirst: List<WebSession>, limit: Int = MAX_FILE_BYTES): List<WebSession> {
            var visits = oldestFirst
            var size = encodedBytes(visits)
            while (size > limit && visits.size > 1) {
                visits = visits.drop(1)
                size = encodedBytes(visits)
            }
            if (size <= limit || visits.isEmpty()) return visits
            val newest = visits.last()
            var storage = newest.localStorage
            var navigations = newest.navigations
            var over = size - limit
            // Drop by an estimate of each entry's encoded size, then check the real size once and go on if needed.
            while (storage.isNotEmpty() || navigations.isNotEmpty()) {
                if (over <= 0) {
                    val candidate = visits.dropLast(1) + newest.copy(localStorage = storage, navigations = navigations)
                    over = encodedBytes(candidate) - limit
                    if (over <= 0) return candidate
                }
                val dropStorage = navigations.isEmpty() ||
                    (storage.isNotEmpty() && storage.first().timestampMillis <= navigations.first().timestampMillis)
                over -= 1 + if (dropStorage) {
                    (60 + storage.first().key.orEmpty().length + storage.first().value.orEmpty().length).also { storage = storage.drop(1) }
                } else {
                    (70 + navigations.first().url.length).also { navigations = navigations.drop(1) }
                }
            }
            return visits.dropLast(1) + newest.copy(localStorage = storage, navigations = navigations)
        }

        /** Changes within this window go out as one write. */
        const val COALESCE_MS = 1_000L

        private val ROOT_KEYS = setOf("format", "version", "visits")

        /** The visits of a `web-trail.json` document, oldest first. A bad visit is skipped; what is not understood goes in [notes]. */
        fun parse(root: JSONObject, notes: ReadNotes = ReadNotes()): List<WebSession> {
            SpecJson.checkKeys(root, ROOT_KEYS, notes)
            return SpecJson.lossy(SpecJson.requiredArray(root, "visits"), notes) { WebSession.fromJson(it, notes) }
        }

        /** The `web-trail.json` body (without the envelope); [visits] oldest first. */
        fun documentOf(visits: List<WebSession>): JSONObject =
            JSONObject().put("visits", JSONArray().also { array -> visits.forEach { array.put(it.toJson()) } })

        fun NavigationPhase.toSpec(): WebPhase = when (this) {
            NavigationPhase.STARTED -> WebPhase.STARTED
            NavigationPhase.COMMITTED -> WebPhase.COMMITTED
            NavigationPhase.FINISHED -> WebPhase.FINISHED
            NavigationPhase.REDIRECTED -> WebPhase.REDIRECTED
            NavigationPhase.BLOCKED -> WebPhase.BLOCKED
            NavigationPhase.HISTORY_UPDATED -> WebPhase.HISTORY_UPDATED
            NavigationPhase.OPENED_EXTERNALLY -> WebPhase.OPENED_EXTERNALLY
        }
    }
}
