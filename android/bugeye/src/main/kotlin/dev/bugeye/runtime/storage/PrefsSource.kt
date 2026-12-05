package dev.bugeye.runtime.storage

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import java.io.File

/** The key-value store the preferences editor shows. Every function may run on a background thread. */
internal interface PrefsSource {
    fun snapshot(): Map<String, Any>

    /** Calls [listener] with a full snapshot on every change. Close the result to stop. */
    fun addListener(listener: (Map<String, Any>) -> Unit): AutoCloseable

    fun put(key: String, value: Any)

    fun remove(key: String)

    fun clear()
}

/**
 * Every `SharedPreferences` file of the app, with keys shown as `file/key`. Files created after
 * the editor opens appear the next time it opens.
 */
internal class AppPrefsSource(private val context: Context) : PrefsSource {

    private val files: List<String>
        get() = File(context.applicationInfo.dataDir, "shared_prefs").listFiles { f -> f.name.endsWith(".xml") }
            .orEmpty()
            .map { it.name.removeSuffix(".xml") }
            .sorted()

    private fun prefs(file: String): SharedPreferences = context.getSharedPreferences(file, Context.MODE_PRIVATE)

    override fun snapshot(): Map<String, Any> {
        val out = LinkedHashMap<String, Any>()
        for (file in files) {
            prefs(file).all.forEach { (key, value) -> if (value != null) out["$file/$key"] = value }
        }
        return out
    }

    override fun addListener(listener: (Map<String, Any>) -> Unit): AutoCloseable {
        val registrations = files.map { file ->
            val store = prefs(file)
            val changes = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> listener(snapshot()) }
            store.registerOnSharedPreferenceChangeListener(changes)
            AutoCloseable { store.unregisterOnSharedPreferenceChangeListener(changes) }
        }
        return AutoCloseable { registrations.forEach { it.close() } }
    }

    @Suppress("UNCHECKED_CAST")
    override fun put(key: String, value: Any) {
        val (file, name) = split(key) ?: return
        prefs(file).edit {
            when (value) {
                is Int -> putInt(name, value)
                is Long -> putLong(name, value)
                is Boolean -> putBoolean(name, value)
                is Float -> putFloat(name, value)
                is Double -> putString(name, value.toString())
                is String -> putString(name, value)
                is Set<*> -> putStringSet(name, value as Set<String>)
            }
        }
    }

    override fun remove(key: String) {
        val (file, name) = split(key) ?: return
        prefs(file).edit { remove(name) }
    }

    override fun clear() {
        files.forEach { prefs(it).edit { clear() } }
    }

    private fun split(key: String): Pair<String, String>? {
        val at = key.indexOf('/')
        return if (at <= 0) null else key.substring(0, at) to key.substring(at + 1)
    }
}
