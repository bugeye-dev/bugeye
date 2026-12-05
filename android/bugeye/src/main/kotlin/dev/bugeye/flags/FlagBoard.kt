package dev.bugeye.flags

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The flags the host registered plus which of them are switched on. The on/off state is
 * persisted, so a flag stays on across restarts while you test.
 */
class FlagBoard(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    private val _registered = MutableStateFlow<List<Flag>>(emptyList())
    val registered: StateFlow<List<Flag>> = _registered.asStateFlow()

    private val _enabled = MutableStateFlow(load())

    /** Keys of the flags currently switched on. */
    val enabled: StateFlow<Set<String>> = _enabled.asStateFlow()

    /** Adds flags to the board; a flag whose key is already registered is replaced in place. */
    fun register(flags: List<Flag>) {
        _registered.value = flags.fold(_registered.value) { acc, flag ->
            val index = acc.indexOfFirst { it.key == flag.key }
            if (index >= 0) acc.toMutableList().also { it[index] = flag } else acc + flag
        }
    }

    fun set(flag: Flag, isEnabled: Boolean) {
        val updated = if (isEnabled) _enabled.value + flag.key else _enabled.value - flag.key
        _enabled.value = updated
        prefs.edit { putStringSet(KEY_ENABLED, updated) }
    }

    private fun load(): Set<String> = prefs.getStringSet(KEY_ENABLED, emptySet()).orEmpty().toSet()

    private companion object {
        const val PREFS_FILE = "bugeye_flags"
        const val KEY_ENABLED = "enabled"
    }
}
