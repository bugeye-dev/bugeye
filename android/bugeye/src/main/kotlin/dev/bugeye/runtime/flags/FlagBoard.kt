package dev.bugeye.runtime.flags

import android.content.Context
import dev.bugeye.FlagsListener
import dev.bugeye.flags.Flag
import dev.bugeye.runtime.persist.BugeyeStorage
import dev.bugeye.runtime.persist.LegacyMigration
import dev.bugeye.runtime.persist.LegacyPrefs
import dev.bugeye.runtime.persist.LoadGate
import dev.bugeye.runtime.persist.ReadNotes
import dev.bugeye.runtime.persist.ReadOnlyReason
import dev.bugeye.runtime.persist.ReadOnlyState
import dev.bugeye.runtime.persist.SpecJson
import dev.bugeye.runtime.persist.WriteCoalescer
import dev.bugeye.runtime.persist.SharedPreferencesLegacy
import dev.bugeye.runtime.persist.SpecFile
import dev.bugeye.runtime.persist.StorageDir
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * The flags the host registered plus which of them were switched on or off by hand
 * (`flags.json`, spec `bugeye/flags`, `overrides: {key: bool}`). Those choices are persisted, so a
 * flag keeps its state across restarts while you test; a flag nobody touched follows its declared
 * default.
 *
 * Thread-safety: the registered flags (with their defaults) and the overrides are immutable values
 * behind StateFlows, replaced under one private lock. [isEnabled], [register], [set] and
 * [addListener] may be called from any thread. The overrides load first on the I/O thread; the
 * [isEnabled] reads wait (bounded, up to one second, so call it off the main thread if the app has
 * just started) for that load, so an early read returns the persisted override instead of the
 * default. A [set] never waits: it changes memory at once, and the file is written from memory
 * after the load, with the loaded overrides underneath the early ones, so nothing is lost.
 */
internal class FlagBoard(
    private val dir: StorageDir,
    private val legacyPrefs: (() -> LegacyPrefs?)? = null,
    private val newFile: (File) -> SpecFile = { SpecFile(it, FORMAT) },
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

    /** The state chosen by hand per flag key; absent keys follow their default. */
    val overrides: StateFlow<Map<String, Boolean>> = _overrides.asStateFlow()

    private val readOnly = ReadOnlyState()

    /** Why changes are not saved, or null. Shown on the Flags screen. */
    val readOnlyReason: StateFlow<ReadOnlyReason?> = readOnly.reason

    private val writer = WriteCoalescer(delayMs = 0) {
        file.writeDocument(documentOf(_overrides.value))
        readOnly.update(file)
    }

    init {
        BugeyeStorage.post { load() }
    }

    /** Adds flags to the board; a flag whose key is already registered is replaced in place. */
    fun register(flags: List<Flag>) {
        synchronized(lock) {
            _registered.value = flags.fold(_registered.value) { acc, flag ->
                val index = acc.indexOfFirst { it.key == flag.key }
                if (index >= 0) acc.toMutableList().also { it[index] = flag } else acc + flag
            }
        }
    }

    fun isEnabled(flag: Flag, overrides: Map<String, Boolean>): Boolean =
        overrides[flag.key] ?: flag.defaultEnabled

    /** The override if there is one, else the registered default. Any thread; waits (bounded) for the first load. */
    fun isEnabled(key: String): Boolean {
        gate.await()
        val flag = _registered.value.firstOrNull { it.key == key }
        return _overrides.value[key] ?: flag?.defaultEnabled ?: false
    }

    /** Any thread; waits (bounded) for the first load. */
    fun isEnabled(flag: Flag): Boolean {
        gate.await()
        return isEnabled(flag, _overrides.value)
    }

    /**
     * Switches [flag] by hand. Listeners are called on this thread, after the change, with the keys
     * that are enabled at that moment.
     */
    fun set(flag: Flag, isEnabled: Boolean) = set(flag.key, isEnabled)

    fun set(key: String, isEnabled: Boolean) {
        val enabledKeys = synchronized(lock) {
            val updated = _overrides.value + (key to isEnabled)
            _overrides.value = updated
            _registered.value.filter { isEnabled(it, updated) }.mapTo(mutableSetOf()) { it.key }
        }
        writer.markDirty()
        listeners.forEach { it.onFlagsChanged(enabledKeys) }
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

        private val ROOT_KEYS = setOf("format", "version", "overrides")

        /**
         * The overrides of a `flags.json` document. An override whose value is not a boolean is a bad
         * record (reader rule 3): it is skipped, the rest are kept, and the next write drops it. An
         * unknown key at the top is recorded in [notes].
         */
        fun parse(root: JSONObject, notes: ReadNotes = ReadNotes()): Map<String, Boolean> {
            SpecJson.checkKeys(root, ROOT_KEYS, notes)
            val map = root.optJSONObject("overrides") ?: throw IllegalArgumentException("overrides missing")
            val overrides = LinkedHashMap<String, Boolean>()
            for (key in map.keys()) {
                (map.opt(key) as? Boolean)?.let { overrides[key] = it }
            }
            return overrides
        }

        /** The `flags.json` body (without the envelope). */
        fun documentOf(overrides: Map<String, Boolean>): JSONObject =
            JSONObject().put("overrides", JSONObject().also { out -> overrides.forEach { (k, v) -> out.put(k, v) } })
    }
}
