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

/**
 * The mock rules (`mock-rules.json`, spec `bugeye/mock-rules`).
 *
 * Rules must survive process death (that is the whole point of sitting in a mocked state while
 * using the app), but they are also read on every single request, so the authoritative copy is
 * kept in memory ([rules]) and written through to disk, on the I/O thread, after a change.
 *
 * Edits never depend on the load having finished. An edit changes memory at once and, until the
 * first load completes, is also remembered as an operation; the load then replays those
 * operations over what it read, so old and new rules are both there. The file is written from the
 * memory state *after* the load (the write is queued behind it), never from a snapshot taken
 * earlier, so no timeout can make a partial list replace the file. Only [firstMatch] waits (bounded)
 * on the load gate; it holds no lock while it matches.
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

    private val _loaded = MutableStateFlow(false)

    /** True once the first load has finished, so [findById] can be trusted for a rule saved earlier. */
    val isLoaded: StateFlow<Boolean> = _loaded.asStateFlow()

    private val readOnly = ReadOnlyState()

    /** Why changes are not saved, or null. Shown on the Mocks screen. */
    val readOnlyReason: StateFlow<ReadOnlyReason?> = readOnly.reason

    /** Guarded by [lock]: edits made before the first load finished, in order. */
    private val beforeLoad = ArrayList<(List<MockRule>) -> List<MockRule>>()
    private var loaded = false

    private val writer = WriteCoalescer(delayMs = 0) {
        file.writeDocument(documentOf(_rules.value))
        readOnly.update(file)
    }

    init {
        BugeyeStorage.post { load() }
    }

    /**
     * Hot path: called from OkHttp threads for every request. Reads the in-memory list only,
     * never touches disk. The first enabled rule in list order that matches wins.
     */
    fun resolve(method: String, url: String, headers: List<Pair<String, String>> = emptyList()): MockOutcome? =
        firstMatch(method, url, headers)?.let { rule -> rule.toOutcome().identifiedAs(rule) }

    /** The first enabled rule in list order that matches the request, or null. */
    fun firstMatch(method: String, url: String, headers: List<Pair<String, String>> = emptyList()): MockRule? {
        gate.await()
        // A rule that fails while matching is skipped; it never stops the rules after it.
        return _rules.value.firstOrNull { rule -> runCatching { rule.matches(method, url, headers) }.getOrDefault(false) }
    }

    /** [this] stamped with the id and name of the [rule] that produced it. */
    private fun MockOutcome.identifiedAs(rule: MockRule): MockOutcome = when (this) {
        is MockOutcome.Respond -> copy(ruleId = rule.id, ruleName = rule.name)
        is MockOutcome.Fail -> copy(ruleId = rule.id, ruleName = rule.name)
        is MockOutcome.Passthrough -> copy(ruleId = rule.id, ruleName = rule.name)
    }

    fun upsert(rule: MockRule) = change { list ->
        val index = list.indexOfFirst { it.id == rule.id }
        if (index >= 0) list.toMutableList().also { it[index] = rule } else list + rule
    }

    /**
     * Appends [incoming] after the rules already here. An id that is already taken (by an existing rule
     * or an earlier incoming one) is replaced by a new one. Returns how many rules got a new id.
     * Waits for the first load, so the count is real: call off the main thread.
     */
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

    /** A rule taken out of the list and where it was, so [restore] can put it back. */
    data class Deleted(val rule: MockRule, val index: Int)

    /** Removes the rule with [id]. Returns what was removed, or null when there was no such rule. */
    fun delete(id: String): Deleted? {
        var removed: Deleted? = null
        change { list ->
            val index = list.indexOfFirst { it.id == id }
            removed = if (index >= 0) Deleted(list[index], index) else null
            if (index >= 0) list.toMutableList().also { it.removeAt(index) } else list
        }
        return removed
    }

    /** Puts a [delete]d rule back at its old position (or the end, if the list is now shorter). */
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

        /**
         * The rules of a `mock-rules.json` document. A bad rule is skipped; a missing `rules` array
         * is an error. Anything not understood is recorded in [notes].
         */
        fun parse(root: JSONObject, notes: ReadNotes = ReadNotes()): List<MockRule> {
            SpecJson.checkKeys(root, ROOT_KEYS, notes)
            return SpecJson.lossy(SpecJson.requiredArray(root, "rules"), notes) { MockRule.fromJson(it, notes) }
        }

        /** The `mock-rules.json` body (without the envelope) for [rules]. */
        fun documentOf(rules: List<MockRule>): JSONObject =
            JSONObject().put("rules", JSONArray().also { array -> rules.forEach { array.put(it.toJson()) } })
    }
}
