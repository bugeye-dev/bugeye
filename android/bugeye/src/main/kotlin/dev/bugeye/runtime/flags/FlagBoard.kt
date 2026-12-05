package dev.bugeye.runtime.flags

import android.content.Context
import androidx.core.content.edit
import dev.bugeye.FlagsListener
import dev.bugeye.flags.Flag
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The flags the host registered plus which of them were switched on or off by hand. Those
 * choices are persisted, so a flag keeps its state across restarts while you test; a flag nobody
 * touched follows its declared default.
 */
internal class FlagBoard(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
    private val listeners = CopyOnWriteArrayList<FlagsListener>()

    private val _registered = MutableStateFlow<List<Flag>>(emptyList())
    val registered: StateFlow<List<Flag>> = _registered.asStateFlow()

    private val _overrides = MutableStateFlow(load())

    /** The state chosen by hand per flag key; absent keys follow their default. */
    val overrides: StateFlow<Map<String, Boolean>> = _overrides.asStateFlow()

    /** Adds flags to the board; a flag whose key is already registered is replaced in place. */
    @Synchronized
    fun register(flags: List<Flag>) {
        _registered.value = flags.fold(_registered.value) { acc, flag ->
            val index = acc.indexOfFirst { it.key == flag.key }
            if (index >= 0) acc.toMutableList().also { it[index] = flag } else acc + flag
        }
    }

    fun isEnabled(flag: Flag, overrides: Map<String, Boolean> = _overrides.value): Boolean =
        overrides[flag.key] ?: flag.defaultEnabled

    fun isEnabled(key: String): Boolean {
        val flag = _registered.value.firstOrNull { it.key == key }
        return _overrides.value[key] ?: flag?.defaultEnabled ?: false
    }

    fun set(flag: Flag, isEnabled: Boolean) {
        val updated = synchronized(this) { (_overrides.value + (flag.key to isEnabled)).also { _overrides.value = it } }
        prefs.edit {
            putStringSet(KEY_ENABLED, updated.filterValues { it }.keys)
            putStringSet(KEY_DISABLED, updated.filterValues { !it }.keys)
        }
        val enabledKeys = _registered.value.filter { isEnabled(it, updated) }.mapTo(mutableSetOf()) { it.key }
        listeners.forEach { it.onFlagsChanged(enabledKeys) }
    }

    fun addListener(listener: FlagsListener): AutoCloseable {
        listeners += listener
        return AutoCloseable { listeners -= listener }
    }

    private fun load(): Map<String, Boolean> {
        val on = prefs.getStringSet(KEY_ENABLED, emptySet()).orEmpty().associateWith { true }
        val off = prefs.getStringSet(KEY_DISABLED, emptySet()).orEmpty().associateWith { false }
        return on + off
    }

    private companion object {
        const val PREFS_FILE = "bugeye_flags"
        const val KEY_ENABLED = "enabled"
        const val KEY_DISABLED = "disabled"
    }
}
