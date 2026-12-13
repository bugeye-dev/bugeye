package dev.bugeye.runtime.flags

import android.content.Context
import android.os.Handler
import android.os.Looper
import dev.bugeye.FlagsListener
import dev.bugeye.flags.Flag
import dev.bugeye.runtime.persist.BugeyeStorage
import dev.bugeye.runtime.persist.LegacyMigration
import dev.bugeye.runtime.persist.LegacyPrefs
import dev.bugeye.runtime.persist.LoadGate
import dev.bugeye.runtime.persist.ReadNotes
import dev.bugeye.runtime.persist.ReadOnlyReason
import dev.bugeye.runtime.persist.ReadOnlyState
import dev.bugeye.runtime.persist.SharedPreferencesLegacy
import dev.bugeye.runtime.persist.SpecFile
import dev.bugeye.runtime.persist.SpecJson
import dev.bugeye.runtime.persist.StorageDir
import dev.bugeye.runtime.persist.WriteCoalescer
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * Registered flags plus hand-set overrides, persisted in `flags.json`. Safe from any thread.
 * [isEnabled] waits up to one second for the first load, so an early read sees the saved override.
 * [set] never waits, and the loaded overrides go underneath the early ones when written.
 */
internal class FlagBoard(
    private val dir: StorageDir,
    private val legacyPrefs: (() -> LegacyPrefs?)? = null,
    private val newFile: (File) -> SpecFile = { SpecFile(it, FORMAT) },
    private val runOnMain: (Runnable) -> Unit = ::postToMain,
) {
    constructor(context: Context) : this(
        dir = StorageDir(context),
        legacyPrefs = { SharedPreferencesLegacy(context, LEGACY_PREFS) },
    )

    private val lock = Any()
    private val listeners = CopyOnWriteArrayList<FlagsListener>()
    private val gate = LoadGate()
    private val file: SpecFile by lazy { newFile(dir.file(FILE_NAME)) }

    private val _registered = MutableStateFlow<List<Flag>>(emptyList())
    val registered: StateFlow<List<Flag>> = _registered.asStateFlow()

    private val _overrides = MutableStateFlow<Map<String, Boolean>>(emptyMap())

    val overrides: StateFlow<Map<String, Boolean>> = _overrides.asStateFlow()

    private val readOnly = ReadOnlyState()

    val readOnlyReason: StateFlow<ReadOnlyReason?> = readOnly.reason

    private val writer = WriteCoalescer(delayMs = 0) {
        file.writeDocument(documentOf(_overrides.value))
        readOnly.update(file)
    }

    init {
        BugeyeStorage.post { load() }
    }

    fun register(flags: List<Flag>) {
        synchronized(lock) {
            _registered.value = flags.fold(_registered.value) { acc, flag ->
                val index = acc.indexOfFirst { it.key == flag.key }
                if (index >= 0) acc.toMutableList().also { it[index] = flag } else acc + flag
            }
        }
    }

    fun isEnabled(flag: Flag, overrides: Map<String, Boolean>): Boolean = overrides[flag.key] ?: flag.defaultEnabled

    fun isEnabled(key: String): Boolean {
        gate.await()
        val flag = _registered.value.firstOrNull { it.key == key }
        return _overrides.value[key] ?: flag?.defaultEnabled ?: false
    }

    fun isEnabled(flag: Flag): Boolean {
        gate.await()
        return isEnabled(flag, _overrides.value)
    }

    /** Listeners run on the main thread, after the change. */
    fun set(flag: Flag, isEnabled: Boolean) = set(flag.key, isEnabled)

    fun set(key: String, isEnabled: Boolean) = update(key, isEnabled)

    /** Drops the hand-set value, so the flag follows its default again. Listeners run as for [set]. */
    fun reset(key: String) = update(key, null)

    private fun update(key: String, isEnabled: Boolean?) {
        val enabledKeys = synchronized(lock) {
            val updated = if (isEnabled == null) _overrides.value - key else _overrides.value + (key to isEnabled)
            _overrides.value = updated
            _registered.value.filter { isEnabled(it, updated) }.mapTo(mutableSetOf()) { it.key }
        }
        writer.markDirty()
        if (listeners.isEmpty()) return
        runOnMain { listeners.forEach { it.onFlagsChanged(enabledKeys) } }
    }

    fun addListener(listener: FlagsListener): AutoCloseable {
        listeners += listener
        return AutoCloseable { listeners -= listener }
    }

    private fun load() {
        var onDisk: Map<String, Boolean> = emptyMap()
        try {
            file.guardedLoad {
                legacyPrefs?.invoke()?.let { LegacyMigration.migrateFlags(it, file) }
                val read = file.readDocument { root, notes -> parse(root, notes) }
                if (read is SpecFile.DocumentRead.Loaded) onDisk = read.value
            }
        } finally {
            // Anything set before the load finished wins over what was on disk, key by key.
            synchronized(lock) {
                _overrides.value = onDisk + _overrides.value
            }
            readOnly.update(file)
            gate.open()
        }
    }

    companion object {
        const val FORMAT = "bugeye/flags"
        const val FILE_NAME = "flags.json"
        const val LEGACY_PREFS = "bugeye_flags"
        const val LEGACY_KEY_ENABLED = "enabled"
        const val LEGACY_KEY_DISABLED = "disabled"

        private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

        private fun postToMain(task: Runnable) {
            if (Looper.myLooper() == Looper.getMainLooper()) task.run() else mainHandler.post(task)
        }

        private val ROOT_KEYS = setOf("format", "version", "overrides")

        /** A non-boolean override is a bad record (reader rule 3): skipped, and dropped on the next write. */
        fun parse(root: JSONObject, notes: ReadNotes = ReadNotes()): Map<String, Boolean> {
            SpecJson.checkKeys(root, ROOT_KEYS, notes)
            val map = root.optJSONObject("overrides") ?: throw IllegalArgumentException("overrides missing")
            val overrides = LinkedHashMap<String, Boolean>()
            for (key in map.keys()) {
                (map.opt(key) as? Boolean)?.let { overrides[key] = it }
            }
            return overrides
        }

        fun documentOf(overrides: Map<String, Boolean>): JSONObject =
            JSONObject().put("overrides", JSONObject().also { out -> overrides.forEach { (k, v) -> out.put(k, v) } })
    }
}
