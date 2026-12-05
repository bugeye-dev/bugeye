package dev.bugeye.storage

import android.content.SharedPreferences

/**
 * The key-value store the preferences editor shows. Implement it over DataStore, SharedPreferences
 * or anything else, and hand it to `Bugeye.setPrefsSource`.
 *
 * Values are limited to `Int`, `Long`, `Boolean`, `Float`, `Double`, `String` and `Set<String>`.
 * Every function may be called from a background thread.
 */
public interface PrefsSource {
    /** The full key-value snapshot as of now. */
    public fun snapshot(): Map<String, Any>

    /**
     * Calls [listener] with a full snapshot whenever the contents change. Close the result to
     * stop listening.
     */
    public fun addListener(listener: (Map<String, Any>) -> Unit): AutoCloseable

    /** Stores [value] under [key], replacing any existing value. */
    public fun put(key: String, value: Any)

    /** Removes [key]. */
    public fun remove(key: String)

    /** Removes every entry. */
    public fun clear()
}

/** A [PrefsSource] over a [SharedPreferences] file. */
public class SharedPrefsSource(private val prefs: SharedPreferences) : PrefsSource {

    override fun snapshot(): Map<String, Any> =
        prefs.all.mapNotNull { (key, value) -> value?.let { key to it } }.toMap()

    override fun addListener(listener: (Map<String, Any>) -> Unit): AutoCloseable {
        val changes = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            listener(snapshot())
        }
        prefs.registerOnSharedPreferenceChangeListener(changes)
        return AutoCloseable { prefs.unregisterOnSharedPreferenceChangeListener(changes) }
    }

    @Suppress("UNCHECKED_CAST")
    override fun put(key: String, value: Any) {
        val editor = prefs.edit()
        when (value) {
            is Int -> editor.putInt(key, value)
            is Long -> editor.putLong(key, value)
            is Boolean -> editor.putBoolean(key, value)
            is Float -> editor.putFloat(key, value)
            is Double -> editor.putString(key, value.toString())
            is String -> editor.putString(key, value)
            is Set<*> -> editor.putStringSet(key, value as Set<String>)
            else -> return
        }
        editor.apply()
    }

    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    override fun clear() {
        prefs.edit().clear().apply()
    }
}
