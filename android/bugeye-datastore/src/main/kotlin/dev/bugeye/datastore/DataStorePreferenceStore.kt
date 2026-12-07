package dev.bugeye.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import dev.bugeye.preferences.PreferenceStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach

/** Reads the app's own instance and writes through `edit`, so its in-memory state never goes stale. */
internal class DataStorePreferenceStore(override val name: String, private val dataStore: DataStore<Preferences>) :
    PreferenceStore {

    override val kind: String get() = "DataStore"

    override fun observe(listener: (Map<String, Any>) -> Unit): AutoCloseable {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        dataStore.data
            .onEach { prefs -> listener(prefs.asMap().entries.associate { (key, value) -> key.name to value }) }
            // A failed read ends the stream; the app's own collector sees the same error.
            .catch { }
            .launchIn(scope)
        return AutoCloseable { scope.cancel() }
    }

    override suspend fun put(key: String, value: Any) {
        dataStore.edit { prefs ->
            when (value) {
                is Boolean -> prefs[booleanPreferencesKey(key)] = value

                is Int -> prefs[intPreferencesKey(key)] = value

                is Long -> prefs[longPreferencesKey(key)] = value

                is Float -> prefs[floatPreferencesKey(key)] = value

                is Double -> prefs[doublePreferencesKey(key)] = value

                is String -> prefs[stringPreferencesKey(key)] = value

                is Set<*> -> prefs[stringSetPreferencesKey(key)] = value.filterIsInstance<String>().toSet()

                else -> throw IllegalArgumentException(
                    "Preferences DataStore can't edit a ${value.javaClass.simpleName}",
                )
            }
        }
    }

    // Keys match by name alone, so any key type removes the entry.
    override suspend fun remove(key: String) {
        dataStore.edit { it.remove(stringPreferencesKey(key)) }
    }

    override suspend fun clear() {
        dataStore.edit { it.clear() }
    }

    override fun equals(other: Any?): Boolean =
        other is DataStorePreferenceStore && other.name == name && other.dataStore === dataStore

    override fun hashCode(): Int = 31 * name.hashCode() + System.identityHashCode(dataStore)
}
