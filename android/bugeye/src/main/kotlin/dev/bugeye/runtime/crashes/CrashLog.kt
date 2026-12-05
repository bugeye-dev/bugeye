package dev.bugeye.runtime.crashes

import android.content.Context
import dev.bugeye.runtime.crashes.CrashEntry
import dev.bugeye.runtime.persist.BugeyeStorage
import dev.bugeye.runtime.persist.LegacyMigration
import dev.bugeye.runtime.persist.ReadOnlyReason
import dev.bugeye.runtime.persist.ReadOnlyState
import dev.bugeye.runtime.persist.SpecFile
import dev.bugeye.runtime.persist.SpecJson
import dev.bugeye.runtime.persist.StorageDir
import dev.bugeye.runtime.persist.UnknownContentException
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * Appended to `crashes.jsonl`. An uncaught exception waits for the disk (`synchronous = true`).
 * Lines a newer build wrote are hidden but kept byte for byte. Only corrupt lines are dropped.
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

    private class Line(val record: CrashRecord?, val raw: String) {
        val isFatal: Boolean get() = record?.isFatal == true
    }

    private val _records = MutableStateFlow<List<CrashRecord>>(emptyList())

    val records: StateFlow<List<CrashRecord>> = _records.asStateFlow()

    private val readOnly = ReadOnlyState()

    val readOnlyReason: StateFlow<ReadOnlyReason?> = readOnly.reason

    private val file: SpecFile by lazy { newFile(dir.file(FILE_NAME)) }

    /** Critical lane only. */
    private var persisted: List<Line> = emptyList()

    /** Critical lane only. */
    private var needsRewrite = false

    init {
        BugeyeStorage.postCritical { load() }
    }

    fun add(entry: CrashEntry, synchronous: Boolean = false) = record(CrashRecord.of(entry), synchronous)

    /** Async, except `synchronous = true` for the crash path, which waits (bounded) for the disk. */
    fun record(record: CrashRecord, synchronous: Boolean = false) {
        val entry = record.capped()
        if (synchronous) {
            BugeyeStorage.sync { apply(entry) }
        } else {
            BugeyeStorage.postCritical { apply(entry) }
        }
    }

    fun clear() {
        BugeyeStorage.postCritical {
            persisted = emptyList()
            needsRewrite = false
            file.remove()
            publish()
        }
    }

    fun findById(id: String): CrashRecord? = _records.value.firstOrNull { it.id == id }

    private fun load() {
        file.guardedLoad {
            legacyFile?.invoke()?.let { LegacyMigration.migrateCrashes(it, file) }
            when (val read = file.readLines()) {
                is SpecFile.LinesRead.Loaded -> {
                    var corrupt = 0
                    val decoded = read.lines.mapNotNull { line ->
                        try {
                            Line(CrashRecord.fromJson(JSONObject(line)).capped(), line)
                        } catch (_: UnknownContentException) {
                            Line(null, line)
                        } catch (_: Exception) {
                            // A torn last line (the process died mid-write) or any other bad line is dropped.
                            corrupt++
                            null
                        }
                    }
                    needsRewrite = corrupt > 0 || decoded.size > CAPACITY
                    val loaded = trim(decoded.asReversed())
                    // Anything recorded before the load finished is already in `persisted`, newest first.
                    persisted = trim(persisted + loaded)
                }

                else -> Unit
            }
        }
        publish()
    }

    private fun apply(entry: CrashRecord) {
        val line = Line(entry, SpecJson.text(entry.toJson()))
        val combined = listOf(line) + persisted
        persisted = trim(combined)
        if (persisted.size < combined.size || needsRewrite) {
            if (file.rewrite(persisted.asReversed().map { it.raw })) needsRewrite = false
        } else {
            file.append(line.raw)
        }
        publish()
    }

    private fun trim(newestFirst: List<Line>): List<Line> = CrashTrimPolicy.trim(newestFirst, CAPACITY) { it.isFatal }

    @Volatile
    private var stored: List<String> = emptyList()

    fun storedLines(): List<String> = stored

    private fun publish() {
        _records.value = persisted.mapNotNull { it.record }
        stored = persisted.asReversed().map { it.raw }
        readOnly.update(file)
    }

    companion object {
        const val FORMAT = "bugeye/crash-log"
        const val FILE_NAME = "crashes.jsonl"
        const val LEGACY_FILE_NAME = "bugeye_crashes.jsonl"
        const val CAPACITY = 200
    }
}
