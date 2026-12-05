package dev.bugeye.runtime.mocking

import android.content.Context
import dev.bugeye.mocking.MockOutcome
import dev.bugeye.runtime.persist.BugeyeStorage
import dev.bugeye.runtime.persist.LegacyMigration
import dev.bugeye.runtime.persist.LegacyPrefs
import dev.bugeye.runtime.persist.LoadGate
import dev.bugeye.runtime.persist.ReadNotes
import dev.bugeye.runtime.persist.ReadOnlyReason
import dev.bugeye.runtime.persist.ReadOnlyState
import dev.bugeye.runtime.persist.WriteCoalescer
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

/** Edits before the first load replay over it, and writes come from memory after the load, so a partial list never replaces the file. */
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

    private val _loaded = MutableStateFlow(false)

    val isLoaded: StateFlow<Boolean> = _loaded.asStateFlow()

    private val readOnly = ReadOnlyState()

    val readOnlyReason: StateFlow<ReadOnlyReason?> = readOnly.reason

    private val beforeLoad = ArrayList<(List<MockRule>) -> List<MockRule>>()
    private var loaded = false

    private val writer = WriteCoalescer(delayMs = 0) {
        file.writeDocument(documentOf(_rules.value))
        readOnly.update(file)
    }

    init {
        BugeyeStorage.post { load() }
    }

    /** Hot path, called from OkHttp threads on every request: reads memory only, never disk. */
    fun resolve(method: String, url: String, headers: List<Pair<String, String>> = emptyList()): MockOutcome? =
        firstMatch(method, url, headers)?.let { rule -> rule.toOutcome().identifiedAs(rule) }

    fun firstMatch(method: String, url: String, headers: List<Pair<String, String>> = emptyList()): MockRule? {
        gate.await()
        // A rule that fails while matching is skipped so it can't block the rules after it.
        return _rules.value.firstOrNull { rule -> runCatching { rule.matches(method, url, headers) }.getOrDefault(false) }
    }

    private fun MockOutcome.identifiedAs(rule: MockRule): MockOutcome = when (this) {
        is MockOutcome.Respond -> copy(ruleId = rule.id, ruleName = rule.name)
        is MockOutcome.Fail -> copy(ruleId = rule.id, ruleName = rule.name)
        is MockOutcome.Passthrough -> copy(ruleId = rule.id, ruleName = rule.name)
    }

    fun upsert(rule: MockRule) = change { list ->
        val index = list.indexOfFirst { it.id == rule.id }
        if (index >= 0) list.toMutableList().also { it[index] = rule } else list + rule
    }

    /** Blocks on the first load, so call it off the main thread. */
    fun append(incoming: List<MockRule>): Int {
        gate.await()
        var renumbered = 0
        change { list ->
            renumbered = 0
            val taken = list.mapTo(HashSet()) { it.id }
            list + incoming.map { rule ->
                val unique = if (rule.id in taken) rule.copy(id = SpecJson.newId()).also { renumbered++ } else rule
                taken += unique.id
                unique
            }
        }
        return renumbered
    }

    data class Deleted(val rule: MockRule, val index: Int)

    fun delete(id: String): Deleted? {
        var removed: Deleted? = null
        change { list ->
            val index = list.indexOfFirst { it.id == id }
            removed = if (index >= 0) Deleted(list[index], index) else null
            if (index >= 0) list.toMutableList().also { it.removeAt(index) } else list
        }
        return removed
    }

    fun restore(deleted: Deleted) = change { list ->
        if (list.any { it.id == deleted.rule.id }) {
            list
        } else {
            list.toMutableList().also { it.add(deleted.index.coerceIn(0, it.size), deleted.rule) }
        }
    }

    fun setEnabled(id: String, enabled: Boolean) =
        change { list -> list.map { if (it.id == id) it.copy(enabled = enabled) else it } }

    fun findById(id: String): MockRule? = _rules.value.firstOrNull { it.id == id }

    private fun change(edit: (List<MockRule>) -> List<MockRule>) {
        synchronized(lock) {
            if (!loaded) beforeLoad += edit
            _rules.value = edit(_rules.value)
        }
        writer.markDirty()
    }

    private fun load() {
        var onDisk: List<MockRule> = emptyList()
        try {
            file.guardedLoad {
                legacyPrefs?.invoke()?.let { LegacyMigration.migrateMockRules(it, file) }
                val read = file.readDocument { root, notes -> parse(root, notes) }
                if (read is SpecFile.DocumentRead.Loaded) onDisk = read.value
            }
        } finally {
            synchronized(lock) {
                _rules.value = beforeLoad.fold(onDisk) { list, edit -> edit(list) }
                beforeLoad.clear()
                loaded = true
            }
            readOnly.update(file)
            gate.open()
            _loaded.value = true
        }
    }

    companion object {
        const val FORMAT = "bugeye/mock-rules"
        const val FILE_NAME = "mock-rules.json"
        const val LEGACY_PREFS = "bugeye_mocks"
        const val LEGACY_KEY = "rules"

        private val ROOT_KEYS = setOf("format", "version", "rules")

        fun parse(root: JSONObject, notes: ReadNotes = ReadNotes()): List<MockRule> {
            SpecJson.checkKeys(root, ROOT_KEYS, notes)
            return SpecJson.lossy(SpecJson.requiredArray(root, "rules"), notes) { MockRule.fromJson(it, notes) }
        }

        fun documentOf(rules: List<MockRule>): JSONObject =
            JSONObject().put("rules", JSONArray().also { array -> rules.forEach { array.put(it.toJson()) } })
    }
}
