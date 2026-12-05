package dev.bugeye.runtime.crashes

import android.content.Context
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import dev.bugeye.crashes.CrashEntry

/**
 * Exceptions persisted as JSON lines.
 *
 * This is the one store that writes to disk. A fatal exception is recorded microseconds before the
 * process is torn down, so the write has to complete synchronously on the crashing thread —
 * anything deferred to a coroutine or a background flush would be lost with the process.
 *
 * Append-only, with a rewrite once the file exceeds [MAX_RECORDS], which keeps the crash path to a
 * single small append in the common case. Eviction follows [CrashTrimPolicy]: breadcrumbs and
 * handled errors go before uncaught crashes.
 */
internal class CrashLog(context: Context) {

    private val file = File(context.filesDir, FILE_NAME)
    private val lock = Any()

    /**
     * Ids are reassigned on load, and again on every insert.
     *
     * [CrashEntry]'s own id counter restarts at zero with each process, but this file
     * accumulates across runs — so the persisted records themselves contain duplicate ids before
     * anything new is added. Duplicate ids are fatal in a `LazyColumn` keyed by id, and this is
     * the only persisted store, so it is the only place that can happen. Ids only need to be
     * unique within a session, so reassigning them on load is both safe and sufficient.
     */
    private val idSequence: AtomicLong

    private val _records: MutableStateFlow<List<CrashEntry>>
    val records: StateFlow<List<CrashEntry>> get() = _records.asStateFlow()

    init {
        val loaded = load()
        val restamped = loaded.mapIndexed { index, record ->
            record.copy(id = (loaded.size - index).toLong())
        }
        idSequence = AtomicLong(loaded.size.toLong())
        _records = MutableStateFlow(restamped)
    }

    fun add(incoming: CrashEntry) {
        val record = incoming.copy(id = idSequence.incrementAndGet())
        synchronized(lock) {
            // Update the in-memory view first so the UI is correct even if the disk write fails.
            val combined = listOf(record) + _records.value
            val updated = CrashTrimPolicy.trim(combined, MAX_RECORDS)
            _records.value = updated
            runCatching {
                if (updated.size < combined.size) {
                    // Entries have been evicted; rewrite rather than append.
                    file.writeText(updated.reversed().joinToString("") { it.toJson().toString() + "\n" })
                } else {
                    file.appendText(record.toJson().toString() + "\n")
                }
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            _records.value = emptyList()
            runCatching { file.delete() }
        }
    }

    fun findById(id: Long): CrashEntry? = _records.value.firstOrNull { it.id == id }

    private fun load(): List<CrashEntry> = runCatching {
        if (!file.exists()) return emptyList()
        file.readLines()
            .filter { it.isNotBlank() }
            .mapNotNull { line -> runCatching { JSONObject(line).toRecord() }.getOrNull() }
            .reversed()
            .let { CrashTrimPolicy.trim(it, MAX_RECORDS) }
    }.getOrDefault(emptyList())

    private fun CrashEntry.toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("timestampMillis", timestampMillis)
        put("kind", kind.name)
        put("type", type)
        put("message", message ?: JSONObject.NULL)
        put("stackTrace", stackTrace ?: JSONObject.NULL)
        put("threadName", threadName ?: JSONObject.NULL)
        put("outcome", outcome.name)
    }

    private fun JSONObject.toRecord(): CrashEntry = CrashEntry(
        kind = runCatching { CrashEntry.Kind.valueOf(getString("kind")) }
            .getOrDefault(CrashEntry.Kind.HANDLED),
        type = optString("type"),
        message = if (isNull("message")) null else optString("message"),
        stackTrace = if (isNull("stackTrace")) null else optString("stackTrace"),
        threadName = if (isNull("threadName")) null else optString("threadName"),
        outcome = runCatching {
            CrashEntry.Outcome.valueOf(getString("outcome"))
        }.getOrDefault(CrashEntry.Outcome.NONE),
        id = optLong("id"),
        timestampMillis = optLong("timestampMillis"),
    )

    private companion object {
        const val FILE_NAME = "bugeye_crashes.jsonl"
        const val MAX_RECORDS = 200
    }
}
