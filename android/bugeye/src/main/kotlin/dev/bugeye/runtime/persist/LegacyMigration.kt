package dev.bugeye.runtime.persist

import android.content.Context
import android.os.Build
import androidx.core.content.edit
import dev.bugeye.mocking.FailKind
import dev.bugeye.runtime.crashes.CrashLog
import dev.bugeye.runtime.crashes.CrashKind
import dev.bugeye.runtime.crashes.CrashRecord
import dev.bugeye.runtime.crashes.CrashTrimPolicy
import dev.bugeye.runtime.flags.FlagBoard
import dev.bugeye.runtime.mocking.MockBook
import dev.bugeye.runtime.mocking.MockHeader
import dev.bugeye.runtime.mocking.MockMatchType
import dev.bugeye.runtime.mocking.MockRule
import dev.bugeye.runtime.startup.LaunchRecord
import dev.bugeye.runtime.startup.LaunchStats
import dev.bugeye.runtime.webview.StorageOp
import dev.bugeye.runtime.webview.WebPhase
import dev.bugeye.runtime.webview.WebSession
import dev.bugeye.runtime.webview.WebTrail
import java.io.File
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** The legacy SharedPreferences a store migrates from. A seam, so tests need no `Context`. */
internal interface LegacyPrefs {
    fun string(key: String): String?
    fun stringSet(key: String): Set<String>?

    /** Deletes everything in the legacy file, and the file itself where the platform allows. */
    fun clear()
}

internal class SharedPreferencesLegacy(private val context: Context, private val name: String) : LegacyPrefs {
    private val prefs get() = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    override fun string(key: String): String? = prefs.getString(key, null)

    override fun stringSet(key: String): Set<String>? = prefs.getStringSet(key, null)

    // commit(), not apply(): this runs on the I/O thread, and the file is deleted right after, so the
    // write must be finished first or it would bring the file back.
    override fun clear() {
        prefs.edit(commit = true) { clear() }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            context.deleteSharedPreferences(name)
        } else {
            File(File(context.applicationInfo.dataDir, "shared_prefs"), "$name.xml").delete()
        }
    }
}

/**
 * One-time conversion of the pre-spec stores to spec v1 (see `spec/MIGRATION.md`).
 *
 * Each `migrate...` runs on the I/O thread at the start of its store's first load. It converts only
 * when the new file does not exist yet and the old store does, writes the new file atomically, and
 * only then deletes the old store. If anything fails the old store stays where it is, untouched.
 * Running it again is a no-op.
 *
 * Nothing that was not converted is ever deleted. A legacy file that is still there once the new
 * file exists (conversion was declined, or the delete failed) is moved next to the new files, into
 * the app's no-backup directory as `legacy-<name>`, so old stack traces stop riding along in
 * backups. Mock rules that could not be converted are saved as `mock-rules.unconverted.json` in
 * that directory, and only then is the old preferences key cleared.
 */
internal object LegacyMigration {

    // ---- Crash log ----

    fun migrateCrashes(legacy: File, to: SpecFile) {
        if (to.exists) return setAside(legacy, to)
        if (!legacy.exists()) return
        val lines = try {
            legacy.readText().split('\n').map { it.trimEnd('\r') }.filter { it.isNotBlank() }
        } catch (_: Exception) {
            return
        }
        // Oldest first. A bad line costs only itself.
        val entries = lines.mapNotNull { line ->
            try {
                crashOf(JSONObject(line))
            } catch (_: Exception) {
                null
            }
        }
        if (lines.isNotEmpty() && entries.isEmpty()) return
        val kept = CrashTrimPolicy.trim(entries.asReversed(), CrashLog.CAPACITY)
        if (!to.rewrite(kept.asReversed().map { it.capped().toJson().toString() })) return
        legacy.delete()
    }

    private fun crashOf(json: JSONObject): CrashRecord {
        fun text(key: String): String? = if (json.isNull(key)) null else json.optString(key)
        // An unknown kind falls back to handledError, as it did.
        val kind = when (text("kind")) {
            "UNCAUGHT" -> CrashKind.UNCAUGHT
            "BREADCRUMB" -> CrashKind.BREADCRUMB
            else -> CrashKind.HANDLED_ERROR
        }
        val suppressed = text("outcome") == "SUPPRESSED"
        return CrashRecord(
            kind = kind,
            type = json.getString("type"),
            message = text("message"),
            stackTrace = text("stackTrace"),
            threadName = text("threadName"),
            details = if (suppressed) mapOf(CrashRecord.OUTCOME_KEY to CrashRecord.SUPPRESSED) else emptyMap(),
            timestampMillis = maxOf(0L, json.optLong("timestampMillis")),
        )
    }

    // ---- Mock rules ----

    fun migrateMockRules(legacy: LegacyPrefs, to: SpecFile) {
        val raw = legacy.string(MockBook.LEGACY_KEY)
        if (to.exists) {
            // Rules still in the preferences next to a new file (declined earlier, or restored from a
            // backup): keep them in a no-backup file, then drop the key.
            if (raw != null && saveUnconverted(to, raw)) legacy.clear()
            return
        }
        if (raw == null) return
        val array = try {
            JSONArray(raw)
        } catch (_: Exception) {
            return
        }
        val failed = JSONArray()
        val rules = (0 until array.length()).mapNotNull { index ->
            try {
                mockRuleOf(array.getJSONObject(index))
            } catch (_: Exception) {
                failed.put(array.opt(index))
                null
            }
        }
        if (array.length() > 0 && rules.isEmpty()) return
        if (!to.writeDocument(MockBook.documentOf(rules))) return
        // A rule that failed conversion exists nowhere else: it is saved before the old list goes.
        // The new file exists now, so this migration does not run again.
        if (failed.length() == 0 || saveUnconverted(to, failed.toString())) legacy.clear()
    }

    /**
     * Saves [text], rules that were not converted, as `mock-rules.unconverted.json` beside [to]. A file
     * that is already there is never overwritten with different content. True once the text is on disk.
     */
    private fun saveUnconverted(to: SpecFile, text: String): Boolean {
        val directory = to.file.parentFile ?: return false
        return try {
            directory.mkdirs()
            var target = File(directory, UNCONVERTED_RULES)
            var count = 0
            while (target.exists() && target.readText() != text) {
                target = File(directory, "mock-rules.unconverted-${++count}.json")
            }
            if (!target.exists()) {
                val temp = File(directory, ".${target.name}.tmp")
                temp.writeText(text)
                if (!temp.renameTo(target)) {
                    temp.delete()
                    return false
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun mockRuleOf(old: JSONObject): MockRule {
        fun text(key: String): String? = if (old.isNull(key)) null else old.optString(key)
        val failure = text("failWithError")?.takeIf { it.isNotBlank() }
        val action = if (failure != null) {
            failureOf(failure)
        } else {
            // The old rule always sent its content type; the spec has no implicit one, so it becomes explicit.
            val contentType = text("contentType")?.takeIf { it.isNotBlank() } ?: "application/json"
            MockRule.Action.Respond(
                status = old.optInt("responseCode", 200).coerceIn(100, 599),
                headers = listOf(MockHeader("Content-Type", contentType)),
                body = text("responseBody").orEmpty(),
            )
        }
        val method = text("method")?.trim()?.uppercase(Locale.ROOT)?.takeIf { Regex("^[A-Z]+$").matches(it) }
        val oldId = text("id")?.lowercase(Locale.ROOT)
        return MockRule(
            id = oldId?.takeIf { Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$").matches(it) } ?: SpecJson.newId(),
            name = text("label").orEmpty(),
            enabled = old.optBoolean("enabled", true),
            match = MockRule.Match(
                method = method,
                url = MockRule.UrlMatch(
                    type = if (text("matchType") == "REGEX") MockMatchType.REGEX else MockMatchType.CONTAINS,
                    value = text("pattern").orEmpty(),
                ),
            ),
            action = action,
            delayMs = old.optLong("delayMillis", 0L).coerceIn(0L, MockRule.MAX_DELAY_MS),
        )
    }

    /** The old rule took free text: known words become the enum, anything else a custom message. */
    internal fun failureOf(text: String): MockRule.Action.Fail {
        val word = text.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
        val known = when (word) {
            "timeout", "timedout" -> FailKind.TIMEOUT
            "offline" -> FailKind.OFFLINE
            "connectionlost" -> FailKind.CONNECTION_LOST
            "cannotconnect" -> FailKind.CANNOT_CONNECT
            "dnsfailure" -> FailKind.DNS_FAILURE
            "tls" -> FailKind.TLS
            "cancelled", "canceled" -> FailKind.CANCELLED
            else -> null
        }
        return if (known != null) MockRule.Action.Fail(known) else MockRule.Action.Fail(FailKind.CUSTOM, text)
    }

    // ---- Flags ----

    fun migrateFlags(legacy: LegacyPrefs, to: SpecFile) {
        if (to.exists) return
        val enabled = legacy.stringSet(FlagBoard.LEGACY_KEY_ENABLED)
        val disabled = legacy.stringSet(FlagBoard.LEGACY_KEY_DISABLED)
        if (enabled == null && disabled == null) return
        // Both sets were stored: a flag switched off by hand is an override too.
        val overrides = LinkedHashMap<String, Boolean>()
        disabled.orEmpty().sorted().forEach { overrides[it] = false }
        enabled.orEmpty().sorted().forEach { overrides[it] = true }
        if (!to.writeDocument(FlagBoard.documentOf(overrides))) return
        legacy.clear()
    }

    // ---- Web trail ----

    fun migrateWebTrail(legacy: File, to: SpecFile) {
        if (to.exists) {
            // It may hold tokens: once the new file exists it goes, on every start, even if an
            // earlier delete failed.
            if (legacy.exists()) legacy.delete()
            return
        }
        if (!legacy.exists()) return
        val array = try {
            JSONArray(legacy.readText())
        } catch (_: Exception) {
            return
        }
        // Re-mask everything on the way through: old files kept tokens, raw URLs and raw values.
        // The stored authToken and payload are deliberately not read.
        val visits = (0 until array.length()).mapNotNull { index ->
            try {
                webSessionOf(array.getJSONObject(index)).persistable()
            } catch (_: Exception) {
                null
            }
        }.takeLast(WebTrail.MAX_SESSIONS)
        if (array.length() > 0 && visits.isEmpty()) return
        if (!to.writeDocument(WebTrail.documentOf(visits))) return
        legacy.delete()
    }

    private fun webSessionOf(old: JSONObject): WebSession {
        fun list(key: String): List<JSONObject> {
            val array = old.optJSONArray(key) ?: return emptyList()
            return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
        }
        val phases = mapOf(
            "STARTED" to WebPhase.STARTED,
            "FINISHED" to WebPhase.FINISHED,
            "REDIRECT" to WebPhase.REDIRECTED,
            "BLOCKED" to WebPhase.BLOCKED,
            "HISTORY" to WebPhase.HISTORY_UPDATED,
        )
        val attributes = old.optJSONObject("attributes")
        return WebSession(
            title = old.optString("title"),
            requestedUrl = old.getString("requestedUrl"),
            loadedUrl = old.optString("loadedUrl"),
            attributes = attributes?.keys()?.asSequence()?.associateWith { attributes.optString(it) }.orEmpty(),
            localStorage = list("localStorage").map { entry ->
                val key = entry.optString("key")
                val stamp = maxOf(0L, entry.optLong("timestampMillis"))
                if (key == "localStorage.clear()") {
                    WebSession.StorageWrite(StorageOp.CLEAR, null, null, stamp)
                } else {
                    WebSession.StorageWrite(
                        StorageOp.SET, key, FieldCap.truncate(entry.optString("value"), FieldCap.STORAGE_VALUE), stamp,
                    )
                }
            },
            navigations = list("navigations").map { entry ->
                WebSession.Navigation(
                    url = entry.optString("url"),
                    phase = phases[entry.optString("phase")] ?: WebPhase.HISTORY_UPDATED,
                    timestampMillis = maxOf(0L, entry.optLong("timestampMillis")),
                )
            },
            timestampMillis = maxOf(0L, old.optLong("timestampMillis")),
        )
    }

    // ---- Launch stats ----

    fun migrateLaunchStats(legacy: File, to: SpecFile) {
        if (to.exists) return setAside(legacy, to)
        if (!legacy.exists()) return
        val root = try {
            JSONObject(legacy.readText())
        } catch (_: Exception) {
            return
        }
        val flat = ArrayList<LaunchRecord>()
        for ((key, metric, name) in LAUNCH_NAMES) {
            val array = root.optJSONArray(key) ?: continue
            for (index in 0 until array.length()) {
                val sample = array.optJSONObject(index) ?: continue
                if (!sample.has("durationMillis") || !sample.has("timestampMillis")) continue
                flat += LaunchRecord(
                    metric = metric,
                    name = name,
                    durationMs = maxOf(0L, sample.optLong("durationMillis")),
                    timestampMillis = maxOf(0L, sample.optLong("timestampMillis")),
                )
            }
        }
        val trimmed = LaunchStats.trimmed(flat.sortedBy { it.timestampMillis })
        if (!to.writeDocument(LaunchStats.documentOf(trimmed))) return
        legacy.delete()
    }

    /**
     * Moves a legacy file that is still here although the new file exists out of the backed-up app
     * directory, beside the new files as `legacy-<name>`. Nothing is deleted: an existing target keeps
     * its place and the file gets a numbered name instead.
     */
    private fun setAside(legacy: File, to: SpecFile) {
        if (!legacy.exists()) return
        val directory = to.file.parentFile ?: return
        try {
            directory.mkdirs()
            var target = File(directory, "legacy-${legacy.name}")
            var count = 0
            while (target.exists()) target = File(directory, "legacy-${legacy.name}.${++count}")
            if (legacy.renameTo(target)) return
            legacy.copyTo(target)
            legacy.delete()
        } catch (_: Exception) {
            // It stays where it is and is tried again at the next start.
        }
    }

    private const val UNCONVERTED_RULES = "mock-rules.unconverted.json"

    private val LAUNCH_NAMES = listOf(
        Triple("COLD_START", "coldStart", null),
        Triple("WARM_START", "warmStart", null),
        Triple("HOT_START", "hotStart", null),
        Triple("PRIMARY_CONTENT", "fullyDrawn", null),
        Triple("SECONDARY_CONTENT", "milestone", LaunchRecord.SECONDARY_NAME),
    )
}
