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

/** Which preference files belong to Bugeye itself and which to the framework. */
internal object PrefsFiles {
    private const val OWN_PREFIX = "dev.bugeye."

    private val SYSTEM_PREFIXES = listOf(
        "AwOrigin",
        "WebViewChromium",
        "org.chromium",
        "androidx.",
        "com.android.",
        "com.google.android.",
        "com.google.firebase.",
        "FirebaseAppHeartBeat",
    )

    fun isOwn(file: String) = file.startsWith(OWN_PREFIX)

    fun isSystem(file: String) = SYSTEM_PREFIXES.any { file.startsWith(it) }
}

/** Files written by `EncryptedSharedPreferences` hold Tink keysets next to keys and values that read as noise. */
internal object EncryptedPrefs {
    private val KEYSETS = setOf(
        "__androidx_security_crypto_encrypted_prefs_key_keyset__",
        "__androidx_security_crypto_encrypted_prefs_value_keyset__",
    )

    fun isEncrypted(keys: Collection<String>) = keys.any { it in KEYSETS }

    /** The keyset entries are not the app's keys, so they stay out of the count. */
    fun keyCount(keys: Collection<String>) = keys.count { it !in KEYSETS }
}

/**
 * Every `SharedPreferences` file of the app except Bugeye's own, with keys shown as `file/key`.
 * Files created after the editor opens appear the next time it opens.
 */
internal class AppPrefsSource(private val context: Context) : PrefsSource {

    private val files: List<String>
        get() = File(context.applicationInfo.dataDir, "shared_prefs").listFiles { f -> f.name.endsWith(".xml") }
            .orEmpty()
            .map { it.name.removeSuffix(".xml") }
            .filterNot(PrefsFiles::isOwn)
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

    // Wiping an encrypted file's keysets would make its data unreadable for good.
    override fun clear() {
        files.map(::prefs).filterNot { EncryptedPrefs.isEncrypted(it.all.keys) }.forEach { it.edit { clear() } }
    }

    private fun split(key: String): Pair<String, String>? {
        val at = key.indexOf('/')
        return if (at <= 0) null else key.substring(0, at) to key.substring(at + 1)
    }
}
