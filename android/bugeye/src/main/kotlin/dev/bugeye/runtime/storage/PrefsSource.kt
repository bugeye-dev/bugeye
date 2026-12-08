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

    private const val MIN_OPAQUE_ENTRIES = 8
    private val HEX = Regex("[0-9a-fA-F]{24,}")
    private val BASE64 = Regex("[A-Za-z0-9+/]{16,}={0,2}")
    private val CIPHERTEXT = Regex("[A-Za-z0-9+/_-]{16,}={0,2}")
    private val WORD = Regex("[a-z]{6}")

    private fun mixed(s: String) = s.any { it.isUpperCase() } && s.any { it.isLowerCase() } &&
        s.any { it.isDigit() || it == '+' || it == '/' }

    /** A value that is base64 or base64url of length 16+ with upper, lower and digit or `+/`: not a word, number, UUID or URL. */
    fun looksLikeCiphertext(value: Any?) = value is String && CIPHERTEXT.matches(value) && mixed(value)

    /** A name that is hex of 24+ characters, or mixed base64 of 16+ without `_`, `.` or a lowercase run of six. */
    fun looksOpaque(name: String) =
        HEX.matches(name) || (BASE64.matches(name) && mixed(name) && !WORD.containsMatchIn(name))

    /**
     * A file of 8+ entries where 90% of values look like ciphertext and either 90% of the keys
     * or the file name look opaque: some SDK's own encryption, with no Tink keysets to give it away.
     */
    fun isOpaque(file: String, entries: Map<String, Any?>): Boolean {
        if (entries.size < MIN_OPAQUE_ENTRIES) return false
        if (!atLeast90(entries.values.count(::looksLikeCiphertext), entries.size)) return false
        return looksOpaque(file) || atLeast90(entries.keys.count(::looksOpaque), entries.size)
    }

    private fun atLeast90(count: Int, total: Int) = count * 10 >= total * 9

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

    // Wiping an encrypted file's keysets, or an SDK's ciphertext, would make its data unreadable for good.
    override fun clear() {
        files.filterNot {
            val all = prefs(it).all
            EncryptedPrefs.isEncrypted(all.keys) || EncryptedPrefs.isOpaque(it, all)
        }.forEach { prefs(it).edit { clear() } }
    }

    private fun split(key: String): Pair<String, String>? {
        val at = key.indexOf('/')
        return if (at <= 0) null else key.substring(0, at) to key.substring(at + 1)
    }
}
