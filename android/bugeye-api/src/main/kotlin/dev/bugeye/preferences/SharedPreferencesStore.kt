package dev.bugeye.preferences

import android.content.SharedPreferences

/** Reads and writes the app's own [SharedPreferences] instance, so an encrypted one shows decrypted. */
internal class SharedPreferencesStore(override val name: String, private val prefs: SharedPreferences) :
    PreferenceStore {

    override val kind: String get() = "SharedPreferences"

    override fun observe(listener: (Map<String, Any>) -> Unit): AutoCloseable {
        // The preferences object keeps listeners weakly, so this one lives as long as the registration.
        val changes = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> listener(snapshot()) }
        prefs.registerOnSharedPreferenceChangeListener(changes)
        listener(snapshot())
        return AutoCloseable {
            prefs.unregisterOnSharedPreferenceChangeListener(changes)
        }
    }

    private fun snapshot(): Map<String, Any> =
        prefs.all.entries.mapNotNull { (key, value) -> value?.let { key to it } }.toMap()

    @Suppress("UNCHECKED_CAST")
    override suspend fun put(key: String, value: Any) {
        val edit = prefs.edit()
        when (value) {
            is Boolean -> edit.putBoolean(key, value)
            is Int -> edit.putInt(key, value)
            is Long -> edit.putLong(key, value)
            is Float -> edit.putFloat(key, value)
            is Double -> edit.putString(key, value.toString())
            is String -> edit.putString(key, value)
            is Set<*> -> edit.putStringSet(key, value.filterIsInstance<String>().toSet())
            else -> throw IllegalArgumentException("SharedPreferences can't hold a ${value.javaClass.simpleName}")
        }
        edit.apply()
    }

    override suspend fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    override suspend fun clear() {
        prefs.edit().clear().apply()
    }

    override fun equals(other: Any?): Boolean =
        other is SharedPreferencesStore && other.name == name && other.prefs === prefs

    override fun hashCode(): Int = 31 * name.hashCode() + System.identityHashCode(prefs)
}
