package dev.bugeye.storage

import android.content.SharedPreferences
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * The key-value store the preferences editor shows. Implement it over DataStore, SharedPreferences
 * or anything else, and hand it to `Bugeye.setPrefsSource`.
 *
 * Values are limited to `Int`, `Long`, `Boolean`, `Float`, `Double`, `String` and `Set<String>`.
 */
interface PrefsSource {
    /** Emits the full key-value snapshot now and again whenever it changes. */
    fun entries(): Flow<Map<String, Any>>

    suspend fun put(key: String, value: Any)

    suspend fun remove(key: String)

    suspend fun clear()
}

/** A [PrefsSource] over a [SharedPreferences] file. */
class SharedPrefsSource(private val prefs: SharedPreferences) : PrefsSource {

    override fun entries(): Flow<Map<String, Any>> = callbackFlow {
        fun snapshot(): Map<String, Any> =
            prefs.all.mapNotNull { (key, value) -> value?.let { key to it } }.toMap()

        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            trySend(snapshot())
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(snapshot())
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun put(key: String, value: Any) {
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

    override suspend fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    override suspend fun clear() {
        prefs.edit().clear().apply()
    }
}
