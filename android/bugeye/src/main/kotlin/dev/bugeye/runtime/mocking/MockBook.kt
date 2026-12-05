package dev.bugeye.runtime.mocking

import android.content.Context
import dev.bugeye.mocking.MockOutcome
import dev.bugeye.runtime.persist.BugeyeStorage
import dev.bugeye.runtime.persist.LegacyMigration
import dev.bugeye.runtime.persist.LegacyPrefs
import dev.bugeye.runtime.persist.LoadGate
import dev.bugeye.runtime.persist.SharedPreferencesLegacy
import dev.bugeye.runtime.persist.SpecFile
import dev.bugeye.runtime.persist.SpecJson
import dev.bugeye.runtime.persist.StorageDir
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * The mock rules (`mock-rules.json`, spec `bugeye/mock-rules`).
 *
 * Rules must survive process death (that is the whole point of sitting in a mocked state while
 * using the app), but they are also read on every single request, so the authoritative copy is
 * kept in memory ([rules]) and only written through to disk, on the I/O thread, on mutation. The
 * first load runs ahead of everything else; [resolve] waits on a bounded gate for it instead of
 * answering from an empty list.
 */
internal class MockBook(
    private val dir: StorageDir,
    private val legacyPrefs: (() -> LegacyPrefs?)? = null,
    private val newFile: (File) -> SpecFile = { SpecFile(it, FORMAT) },
) {
    constructor(context: Context) : this(
        dir = StorageDir(context),
        legacyPrefs = { SharedPreferencesLegacy(context, LEGACY_PREFS) },
    )

    private val lock = Any()
    private val gate = LoadGate()
    private val file: SpecFile by lazy { newFile(dir.file(FILE_NAME)) }

    private val _rules = MutableStateFlow<List<MockRule>>(emptyList())
    val rules: StateFlow<List<MockRule>> = _rules.asStateFlow()

    init {
        BugeyeStorage.post { load() }
    }

    /**
     * Hot path: called from OkHttp threads for every request. Reads the in-memory list only —
     * never touches disk. The first enabled rule in list order that matches wins.
     */
    fun resolve(method: String, url: String, headers: List<Pair<String, String>> = emptyList()): MockOutcome? =
        firstMatch(method, url, headers)?.toOutcome()

    /** The first enabled rule in list order that matches the request, or null. */
    fun firstMatch(method: String, url: String, headers: List<Pair<String, String>> = emptyList()): MockRule? {
        gate.await()
        return _rules.value.firstOrNull { it.matches(method, url, headers) }
    }

    fun upsert(rule: MockRule) = change { list ->
        val index = list.indexOfFirst { it.id == rule.id }
        if (index >= 0) list.toMutableList().also { it[index] = rule } else list + rule
    }

    fun delete(id: String) = change { list -> list.filterNot { it.id == id } }

    fun setEnabled(id: String, enabled: Boolean) =
        change { list -> list.map { if (it.id == id) it.copy(enabled = enabled) else it } }

    fun findById(id: String): MockRule? = _rules.value.firstOrNull { it.id == id }

    private fun change(edit: (List<MockRule>) -> List<MockRule>) {
        gate.await()
        val snapshot = synchronized(lock) {
            edit(_rules.value).also { _rules.value = it }
        }
        BugeyeStorage.post { file.writeDocument(documentOf(snapshot)) }
    }

    private fun load() {
        try {
            legacyPrefs?.invoke()?.let { LegacyMigration.migrateMockRules(it, file) }
            val read = file.readDocument { parse(it) }
            if (read is SpecFile.DocumentRead.Loaded) {
                synchronized(lock) { _rules.value = read.value }
            }
        } finally {
            gate.open()
        }
    }

    companion object {
        const val FORMAT = "bugeye/mock-rules"
        const val FILE_NAME = "mock-rules.json"
        const val LEGACY_PREFS = "bugeye_mocks"
        const val LEGACY_KEY = "rules"

        /** The rules of a `mock-rules.json` document. A bad rule is skipped; a missing `rules` array is an error. */
        fun parse(root: JSONObject): List<MockRule> = SpecJson.lossy(SpecJson.requiredArray(root, "rules"), MockRule::fromJson)

        /** The `mock-rules.json` body (without the envelope) for [rules]. */
        fun documentOf(rules: List<MockRule>): JSONObject =
            JSONObject().put("rules", JSONArray().also { array -> rules.forEach { array.put(it.toJson()) } })
    }
}
