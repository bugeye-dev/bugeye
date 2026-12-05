package dev.bugeye.runtime.crashes

import android.content.Context
import dev.bugeye.crashes.CrashEntry
import dev.bugeye.runtime.persist.BugeyeStorage
import dev.bugeye.runtime.persist.LegacyMigration
import dev.bugeye.runtime.persist.SpecFile
import dev.bugeye.runtime.persist.StorageDir
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * The crash log (`crashes.jsonl`, spec `bugeye/crash-log`).
 *
 * All state lives on [BugeyeStorage]'s I/O thread; [records] is the published view, newest first.
 * An uncaught exception is recorded microseconds before the process is torn down, so that one
 * write ([record] with `synchronous = true`) waits until the line is on disk. Everything else is
 * queued.
 *
 * Append-only, with an atomic temp-and-rename rewrite once the log outgrows [CAPACITY] or a bad
 * line was found. Eviction follows [CrashTrimPolicy].
 */
internal class CrashLog(
    private val dir: StorageDir,
    private val legacyFile: (() -> File?)? = null,
    private val newFile: (File) -> SpecFile = { SpecFile(it, FORMAT) },
) {
    constructor(context: Context) : this(
        dir = StorageDir(context),
        legacyFile = { File(context.filesDir, LEGACY_FILE_NAME) },
    )

    private val _records = MutableStateFlow<List<CrashRecord>>(emptyList())

    /** Newest first. The file is the source of truth across launches. */
    val records: StateFlow<List<CrashRecord>> = _records.asStateFlow()

    private val file: SpecFile by lazy { newFile(dir.file(FILE_NAME)) }

    /** On the I/O thread only. Newest first, mirrors the file. */
    private var persisted: List<CrashRecord> = emptyList()

    /** On the I/O thread only. True when the file holds more than [CAPACITY] lines or a bad one. */
    private var needsRewrite = false

    init {
        BugeyeStorage.post { load() }
    }

    /** Records what the host handed over; see [record]. */
    fun add(entry: CrashEntry, synchronous: Boolean = false) = record(CrashRecord.of(entry), synchronous)

    /**
     * Records [record]. Asynchronous, except `synchronous = true` for the crash path, where the
     * line must be on disk before this returns (bounded wait). Safe from any thread.
     */
    fun record(record: CrashRecord, synchronous: Boolean = false) {
        val entry = record.capped()
        if (synchronous) {
            BugeyeStorage.sync { apply(entry) }
        } else {
            BugeyeStorage.post { apply(entry) }
        }
    }

    fun clear() {
        BugeyeStorage.post {
            persisted = emptyList()
            needsRewrite = false
            file.remove()
            publish()
        }
    }

    fun findById(id: String): CrashRecord? = _records.value.firstOrNull { it.id == id }

    private fun load() {
        legacyFile?.invoke()?.let { LegacyMigration.migrateCrashes(it, file) }
        when (val read = file.readLines()) {
            is SpecFile.LinesRead.Loaded -> {
                // A torn last line (the process died mid-write) or any bad line is skipped, not fatal.
                val decoded = read.lines.mapNotNull { line ->
                    try {
                        CrashRecord.fromJson(JSONObject(line)).capped()
                    } catch (_: Exception) {
                        null
                    }
                }
                needsRewrite = decoded.size != read.lines.size || decoded.size > CAPACITY
                val loaded = CrashTrimPolicy.trim(decoded.asReversed(), CAPACITY)
                // Anything recorded before the load finished is already in `persisted`, newest first.
                persisted = CrashTrimPolicy.trim(persisted + loaded, CAPACITY)
            }
            else -> Unit
        }
        publish()
    }

    private fun apply(entry: CrashRecord) {
        val combined = listOf(entry) + persisted
        persisted = CrashTrimPolicy.trim(combined, CAPACITY)
        if (persisted.size < combined.size || needsRewrite) {
            file.rewrite(persisted.asReversed().map { it.toJson().toString() })
            needsRewrite = false
        } else {
            file.append(entry.toJson().toString())
        }
        publish()
    }

    private fun publish() {
        _records.value = persisted
    }

    companion object {
        const val FORMAT = "bugeye/crash-log"
        const val FILE_NAME = "crashes.jsonl"
        const val LEGACY_FILE_NAME = "bugeye_crashes.jsonl"
        const val CAPACITY = 200
    }
}
