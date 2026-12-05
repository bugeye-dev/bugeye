package dev.bugeye.runtime.webview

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
import dev.bugeye.webview.NavigationPhase
import java.io.File
import java.util.WeakHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persisted so a host that relaunches itself keeps the session being investigated.
 * Rewritten whole on the I/O thread, at most about once a second, and on [flush].
 * Holds masked data only. The legacy file is scrubbed the same way and deleted on every start.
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

    val sessions: StateFlow<List<WebSession>> = _sessions.asStateFlow()

    private var onDisk: List<WebSession> = emptyList()

    // Weak so a destroyed web view frees its entry. Only visits opened in this run can be claimed.
    private val ownerVisit = WeakHashMap<Any, String>()
    private val openedThisRun = HashSet<String>()
    private val claimed = HashSet<String>()

    private val readOnly = ReadOnlyState()

    val readOnlyReason: StateFlow<ReadOnlyReason?> = readOnly.reason

    private val writer = WriteCoalescer(coalesceMs) { writeNow() }

    init {
        BugeyeStorage.post { load() }
    }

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
            navigations = incoming.navigations.map {
                WebSession.Navigation(it.url, it.phase.toSpec(), it.timestampMillis)
            },
            timestampMillis = incoming.timestampMillis,
        )
        synchronized(lock) {
            openedThisRun += session.id
            if (incoming.owner != null) {
                claimed += session.id
                ownerVisit[incoming.owner] = session.id
            }
            _sessions.value = (listOf(session) + _sessions.value).take(MAX_SESSIONS)
            forgetEvicted()
        }
        writer.markDirty()
    }

    /**
     * Goes to the owner's visit. With no owner it goes to the newest visit.
     * Writes from a web view that has not started a load yet are dropped.
     */
    fun addLocalStorage(key: String, value: String, owner: Any? = null) {
        val write = if (key == WebVisit.CLEAR_KEY) {
            WebSession.StorageWrite(StorageOp.CLEAR, null, null)
        } else {
            WebSession.StorageWrite(StorageOp.SET, key, FieldCap.truncate(value, FieldCap.STORAGE_VALUE))
        }
        update(owner) { session ->
            session.copy(localStorage = (session.localStorage + write).takeLast(MAX_ENTRIES_PER_SESSION))
        }
    }

    fun addNavigation(url: String, phase: NavigationPhase, owner: Any? = null) {
        val spec = phase.toSpec()
        // onPageStarted is main-frame only, so it is the one phase that may open or claim a visit.
        if (owner != null && phase == NavigationPhase.STARTED) attach(owner, url)
        update(owner) { session ->
            // onPageStarted/onPageFinished repeat for the same URL on some pages, so keep distinct entries.
            val last = session.navigations.lastOrNull()
            if (last?.url == url && last.phase == spec) {
                session
            } else {
                session.copy(
                    navigations = (
                        session.navigations + WebSession.Navigation(
                            url,
                            spec,
                        )
                        ).takeLast(MAX_ENTRIES_PER_SESSION),
                )
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            _sessions.value = emptyList()
            ownerVisit.clear()
            openedThisRun.clear()
            claimed.clear()
        }
        BugeyeStorage.post {
            writer.discard()
            onDisk = emptyList()
            file.remove()
            readOnly.update(file)
            // A visit opened after the clear marked the writer dirty and the discard forgot it, so write it.
            if (_sessions.value.isNotEmpty()) writer.markDirty()
        }
    }

    fun findById(id: String): WebSession? = _sessions.value.firstOrNull { it.id == id }

    private fun forgetEvicted() {
        val live = _sessions.value.mapTo(HashSet()) { it.id }
        openedThisRun.retainAll(live)
        claimed.retainAll(live)
        ownerVisit.values.retainAll(live)
    }

    private fun attach(owner: Any, url: String) {
        val opened = synchronized(lock) {
            val current = _sessions.value
            val hostOpened = current.filter { it.id in openedThisRun && it.id !in claimed }
            // A reused web view moves to the visit the host opened for this exact URL.
            val match = hostOpened.firstOrNull { sameUrl(it.loadedUrl, url) }
                ?: if (current.any { it.id == ownerVisit[owner] }) return else hostOpened.firstOrNull()
            if (match != null) {
                claimed += match.id
                ownerVisit[owner] = match.id
                false
            } else {
                val own = WebSession(title = "", requestedUrl = url, loadedUrl = url)
                ownerVisit[owner] = own.id
                _sessions.value = (listOf(own) + current).take(MAX_SESSIONS)
                forgetEvicted()
                true
            }
        }
        if (opened) writer.markDirty()
    }

    private inline fun update(owner: Any?, transform: (WebSession) -> WebSession) {
        val changed = synchronized(lock) {
            val current = _sessions.value
            val index = if (owner == null) {
                if (current.isEmpty()) return else 0
            } else {
                val id = ownerVisit[owner] ?: return
                current.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return
            }
            val updated = transform(current[index])
            if (updated === current[index]) return
            _sessions.value = current.toMutableList().also { it[index] = updated }
            true
        }
        if (changed) writer.markDirty()
    }

    /** Reads the sessions as they are now, so a burst of changes is one write. Masks here too. */
    private fun writeNow() {
        val masked = _sessions.value.map { it.persistable() }
        // Visits still on disk that this process has not seen (a write racing the first load) stay.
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
                // On disk oldest first, held newest first. Re-masked in case another writer left something.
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

        /** The file holds at most this much encoded JSON (8 MiB). */
        const val MAX_FILE_BYTES = 8 * 1024 * 1024

        private fun encodedBytes(visits: List<WebSession>): Int =
            SpecFile.encodeDocument(FORMAT, documentOf(visits)).toByteArray(Charsets.UTF_8).size

        /** Oldest visits go first. If the newest alone is over [limit], its oldest entries go first. */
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
            // Drop by an estimate of each entry's size, then check the real size once and go on if needed.
            while (storage.isNotEmpty() || navigations.isNotEmpty()) {
                if (over <= 0) {
                    val candidate = visits.dropLast(1) + newest.copy(localStorage = storage, navigations = navigations)
                    over = encodedBytes(candidate) - limit
                    if (over <= 0) return candidate
                }
                val dropStorage = navigations.isEmpty() ||
                    (storage.isNotEmpty() && storage.first().timestampMillis <= navigations.first().timestampMillis)
                over -= 1 + if (dropStorage) {
                    (60 + storage.first().key.orEmpty().length + storage.first().value.orEmpty().length).also {
                        storage =
                            storage.drop(1)
                    }
                } else {
                    (70 + navigations.first().url.length).also { navigations = navigations.drop(1) }
                }
            }
            return visits.dropLast(1) + newest.copy(localStorage = storage, navigations = navigations)
        }

        const val COALESCE_MS = 1_000L

        private val DEFAULT_PORTS = mapOf("http" to "80", "https" to "443")

        /** Lowercase scheme and host, no default port or fragment, and an empty path reads as `/`. */
        fun normalizeUrl(url: String): String {
            val noFragment = url.substringBefore('#')
            val schemeEnd = noFragment.indexOf("://")
            if (schemeEnd < 0) return noFragment
            val scheme = noFragment.substring(0, schemeEnd).lowercase()
            val rest = noFragment.substring(schemeEnd + 3)
            val authorityEnd = rest.indexOfAny(charArrayOf('/', '?')).let { if (it < 0) rest.length else it }
            val authority = rest.substring(0, authorityEnd)
            val tail = rest.substring(authorityEnd)
            val userInfo = authority.substringBeforeLast('@', "").let { if (it.isEmpty()) "" else "$it@" }
            var host = authority.substringAfterLast('@').lowercase()
            val colon = host.lastIndexOf(':')
            if (colon > host.lastIndexOf(']') &&
                host.substring(colon + 1).let { it.isEmpty() || it == DEFAULT_PORTS[scheme] }
            ) {
                host = host.substring(0, colon)
            }
            val path = if (tail.isEmpty() || tail.startsWith('?')) "/$tail" else tail
            return "$scheme://$userInfo$host$path"
        }

        private fun sameUrl(a: String, b: String) = normalizeUrl(a) == normalizeUrl(b)

        private val ROOT_KEYS = setOf("format", "version", "visits")

        fun parse(root: JSONObject, notes: ReadNotes = ReadNotes()): List<WebSession> {
            SpecJson.checkKeys(root, ROOT_KEYS, notes)
            return SpecJson.lossy(SpecJson.requiredArray(root, "visits"), notes) { WebSession.fromJson(it, notes) }
        }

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
