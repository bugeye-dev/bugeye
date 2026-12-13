package dev.bugeye.runtime.bridge

import dev.bugeye.runtime.flags.FlagBoard
import dev.bugeye.runtime.mocking.MockBook
import dev.bugeye.runtime.mocking.MockRule
import dev.bugeye.runtime.persist.BugeyeStorage
import dev.bugeye.runtime.persist.SpecJson
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** What undoes one change. Rules are kept whole, so a deleted one can come back as it was. */
internal sealed interface Undo {
    /** [previous] null means the flag had no hand-set value. */
    data class Flag(val key: String, val previous: Boolean?) : Undo

    data class RemoveRule(val id: String) : Undo

    data class RuleEnabled(val id: String, val previous: Boolean) : Undo

    data class RestoreRule(val rule: MockRule, val index: Int) : Undo
}

internal data class AuditEntry(
    val id: String,
    val timestamp: Long,
    val client: String,
    /** One of [Action]. */
    val action: String,
    /** The flag key or the rule id. */
    val target: String,
    /** A short line for people, such as "Checkout on". */
    val detail: String,
    val undo: Undo,
    val reverted: Boolean = false,
) {
    /** What an agent sees: no undo data, which can hold whole rules. */
    fun toJson(): JSONObject = JSONObject().put("id", id).put("timestamp", timestamp).put("client", client)
        .put("action", action).put("target", target).put("detail", detail).put("reverted", reverted)

    object Action {
        const val SET_FLAG = "setFlag"
        const val ADD_MOCK = "addMock"
        const val ENABLE_MOCK = "enableMock"
        const val DISABLE_MOCK = "disableMock"
        const val DELETE_MOCK = "deleteMock"
    }
}

/**
 * Every write the bridge made, newest first, kept in `bridge-audit.json` so a revert still works after a restart.
 * At [CAPACITY] the oldest reverted entry makes room; if none is reverted the bridge refuses writes.
 */
internal class BridgeAudit(private val file: File, private val clock: () -> Long = System::currentTimeMillis) {
    private val lock = Any()
    private val _entries = MutableStateFlow<List<AuditEntry>>(emptyList())
    val entries: StateFlow<List<AuditEntry>> = _entries.asStateFlow()

    init {
        BugeyeStorage.post { load() }
    }

    /** True when [CAPACITY] changes are kept and every one can still be undone, so none may be dropped. */
    val full: Boolean get() = _entries.value.let { it.size >= CAPACITY && it.none { e -> e.reverted } }

    fun record(client: String, action: String, target: String, detail: String, undo: Undo) {
        val entry = AuditEntry(UUID.randomUUID().toString(), clock(), client, action, target, detail, undo)
        synchronized(lock) {
            var kept = _entries.value
            // Only an entry already undone can make room, so nothing undoable is ever lost.
            if (kept.size >= CAPACITY) {
                kept = kept.toMutableList().also { list ->
                    list.indexOfLast { it.reverted }.takeIf { it >= 0 }?.let { list.removeAt(it) }
                }
            }
            _entries.value = listOf(entry) + kept
        }
        save()
    }

    val revertable: Boolean get() = _entries.value.any { !it.reverted }

    /** Undoes every change not yet undone, newest first, and keeps the entries marked as reverted. Returns the count. */
    fun revertAll(flags: FlagBoard, mocks: MockBook): Int {
        val todo = synchronized(lock) { _entries.value.filter { !it.reverted } }
        for (entry in todo) undo(entry.undo, flags, mocks)
        val done = todo.mapTo(HashSet()) { it.id }
        synchronized(lock) {
            _entries.value = _entries.value.map { if (it.id in done) it.copy(reverted = true) else it }
        }
        save()
        return todo.size
    }

    private fun undo(undo: Undo, flags: FlagBoard, mocks: MockBook) {
        when (undo) {
            is Undo.Flag -> if (undo.previous == null) flags.reset(undo.key) else flags.set(undo.key, undo.previous)
            is Undo.RemoveRule -> mocks.delete(undo.id)
            is Undo.RuleEnabled -> mocks.setEnabled(undo.id, undo.previous)
            is Undo.RestoreRule -> mocks.restore(MockBook.Deleted(undo.rule, undo.index))
        }
    }

    private fun save() = BugeyeStorage.post { write(_entries.value) }

    private fun write(entries: List<AuditEntry>) {
        val temp = File(file.parentFile, file.name + ".tmp")
        file.parentFile?.mkdirs()
        temp.writeText(
            SpecJson.text(
                JSONObject().put(
                    "entries",
                    JSONArray().also { a ->
                        entries.forEach { a.put(encode(it)) }
                    },
                ),
            ),
        )
        if (!temp.renameTo(file)) temp.delete()
    }

    private fun load() {
        val saved = runCatching { decodeAll(file.readText()) }.getOrDefault(emptyList())
        synchronized(lock) {
            val known = _entries.value.mapTo(HashSet()) { it.id }
            _entries.value = _entries.value + saved.filter { it.id !in known }
        }
    }

    companion object {
        const val CAPACITY = 1000

        fun encode(entry: AuditEntry): JSONObject = entry.toJson().put("undo", encode(entry.undo))

        private fun encode(undo: Undo): JSONObject = when (undo) {
            is Undo.Flag -> JSONObject().put("type", "flag").put("key", undo.key)
                .put("previous", undo.previous ?: JSONObject.NULL)

            is Undo.RemoveRule -> JSONObject().put("type", "removeRule").put("id", undo.id)

            is Undo.RuleEnabled -> JSONObject().put("type", "ruleEnabled").put("id", undo.id)
                .put("previous", undo.previous)

            is Undo.RestoreRule -> JSONObject().put("type", "restoreRule").put("rule", undo.rule.toJson())
                .put("index", undo.index)
        }

        fun decodeAll(text: String): List<AuditEntry> {
            val array = JSONObject(text).getJSONArray("entries")
            return (0 until array.length()).mapNotNull { runCatching { decode(array.getJSONObject(it)) }.getOrNull() }
        }

        private fun decode(json: JSONObject): AuditEntry {
            val undo = json.getJSONObject("undo")
            return AuditEntry(
                id = json.getString("id"),
                timestamp = json.getLong("timestamp"),
                client = json.getString("client"),
                action = json.getString("action"),
                target = json.getString("target"),
                detail = json.getString("detail"),
                reverted = json.getBoolean("reverted"),
                undo = when (undo.getString("type")) {
                    "flag" -> Undo.Flag(
                        undo.getString("key"),
                        if (undo.isNull("previous")) null else undo.getBoolean("previous"),
                    )

                    "removeRule" -> Undo.RemoveRule(undo.getString("id"))

                    "ruleEnabled" -> Undo.RuleEnabled(undo.getString("id"), undo.getBoolean("previous"))

                    "restoreRule" -> Undo.RestoreRule(
                        MockRule.fromJson(undo.getJSONObject("rule")),
                        undo.getInt("index"),
                    )

                    else -> throw IllegalArgumentException("unknown undo")
                },
            )
        }
    }
}
