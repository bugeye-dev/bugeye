package dev.bugeye.runtime.startup

import android.content.Context
import dev.bugeye.runtime.persist.BugeyeStorage
import dev.bugeye.runtime.persist.LegacyMigration
import dev.bugeye.runtime.persist.ReadNotes
import dev.bugeye.runtime.persist.ReadOnlyReason
import dev.bugeye.runtime.persist.ReadOnlyState
import dev.bugeye.runtime.persist.SpecFile
import dev.bugeye.runtime.persist.SpecJson
import dev.bugeye.runtime.persist.StorageDir
import dev.bugeye.runtime.persist.UnknownContentException
import dev.bugeye.runtime.persist.WriteCoalescer
import dev.bugeye.startup.LaunchMetric
import dev.bugeye.runtime.startup.LaunchSample
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

internal data class LaunchRecord(
    val metric: String,
    val name: String?,
    val durationMs: Long,
    val timestampMillis: Long,
    val prewarmed: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("metric", metric)
        name?.let { put("name", it) }
        put("durationMs", durationMs)
        put("timestamp", timestampMillis)
        if (prewarmed) put("prewarmed", true)
    }

    fun shownAs(): LaunchMetric? = when (metric) {
        "coldStart" -> LaunchMetric.COLD_START
        "warmStart" -> LaunchMetric.WARM_START
        "hotStart" -> LaunchMetric.HOT_START
        "fullyDrawn" -> LaunchMetric.PRIMARY_CONTENT
        "milestone" -> if (name == SECONDARY_NAME) LaunchMetric.SECONDARY_CONTENT else null
        else -> null
    }

    companion object {
        const val SECONDARY_NAME = "secondaryContent"

        fun of(sample: LaunchSample): LaunchRecord {
            val (metric, name) = when (sample.metric) {
                LaunchMetric.COLD_START -> "coldStart" to null
                LaunchMetric.WARM_START -> "warmStart" to null
                LaunchMetric.HOT_START -> "hotStart" to null
                LaunchMetric.PRIMARY_CONTENT -> "fullyDrawn" to null
                LaunchMetric.SECONDARY_CONTENT -> "milestone" to SECONDARY_NAME
            }
            return LaunchRecord(metric, name, sample.durationMillis, sample.timestampMillis)
        }

        private val METRICS = setOf("coldStart", "warmStart", "hotStart", "fullyDrawn", "milestone")

        private val SAMPLE_KEYS = setOf("metric", "name", "durationMs", "timestamp", "prewarmed")

        fun fromJson(json: JSONObject, notes: ReadNotes = ReadNotes()): LaunchRecord {
            SpecJson.checkKeys(json, SAMPLE_KEYS, notes)
            val metric = SpecJson.string(json, "metric")
            if (metric !in METRICS) throw UnknownContentException("unknown metric")
            val name = SpecJson.optString(json, "name")
            require(name == null || name.isNotEmpty()) { "empty name" }
            require(metric != "milestone" || name != null) { "milestone needs a name" }
            return LaunchRecord(
                metric = metric,
                name = name,
                durationMs = SpecJson.duration(json, "durationMs"),
                timestampMillis = SpecJson.instant(json, "timestamp"),
                prewarmed = SpecJson.boolean(json, "prewarmed", false),
            )
        }
    }
}

/** Persisted, since a cold start is measured once per process and would have nothing to compare. */
internal class LaunchStats(
    private val dir: StorageDir,
    private val legacyFile: (() -> File?)? = null,
    private val newFile: (File) -> SpecFile = { SpecFile(it, FORMAT) },
    coalesceMs: Long = COALESCE_MS,
) {
    constructor(context: Context) : this(
        dir = StorageDir(context),
        legacyFile = { File(context.filesDir, LEGACY_FILE_NAME) },
    )

    private val file: SpecFile by lazy { newFile(dir.file(FILE_NAME)) }
    private val _samples = MutableStateFlow(viewOf(emptyList()))

    val samples: StateFlow<Map<LaunchMetric, List<LaunchSample>>> = _samples.asStateFlow()

    private var onDisk: List<LaunchRecord> = emptyList()

    private val readOnly = ReadOnlyState()

    val readOnlyReason: StateFlow<ReadOnlyReason?> = readOnly.reason

    private val writer = WriteCoalescer(coalesceMs) {
        file.writeDocument(documentOf(onDisk))
        readOnly.update(file)
    }

    init {
        BugeyeStorage.post { load() }
    }

    fun flush() = writer.flush()

    fun add(sample: LaunchSample) {
        if (sample.durationMillis < 0) return
        val record = LaunchRecord.of(sample)
        BugeyeStorage.post {
            onDisk = trimmed(onDisk + record)
            _samples.value = viewOf(onDisk)
            writer.markDirty()
        }
    }

    fun clear() {
        _samples.value = viewOf(emptyList())
        BugeyeStorage.post {
            writer.discard()
            onDisk = emptyList()
            _samples.value = viewOf(emptyList())
            file.remove()
            readOnly.update(file)
        }
    }

    private fun load() {
        file.guardedLoad {
            legacyFile?.invoke()?.let { LegacyMigration.migrateLaunchStats(it, file) }
            val read = file.readDocument { root, notes -> parse(root, notes) }
            if (read is SpecFile.DocumentRead.Loaded) {
                // Samples taken before the load finished are already in `onDisk`, after the loaded ones.
                onDisk = trimmed(read.value + onDisk)
                _samples.value = viewOf(onDisk)
            }
        }
        readOnly.update(file)
    }

    companion object {
        const val FORMAT = "bugeye/launch-stats"
        const val FILE_NAME = "launch-stats.json"
        const val LEGACY_FILE_NAME = "bugeye_launch_stats.json"
        const val MAX_SAMPLES = 11

        const val COALESCE_MS = 1_000L

        private val ROOT_KEYS = setOf("format", "version", "samples")

        fun parse(root: JSONObject, notes: ReadNotes = ReadNotes()): List<LaunchRecord> {
            SpecJson.checkKeys(root, ROOT_KEYS, notes)
            return SpecJson.lossy(SpecJson.requiredArray(root, "samples"), notes) { LaunchRecord.fromJson(it, notes) }
        }

        fun documentOf(records: List<LaunchRecord>): JSONObject =
            JSONObject().put("samples", JSONArray().also { array -> records.forEach { array.put(it.toJson()) } })

        fun trimmed(oldestFirst: List<LaunchRecord>): List<LaunchRecord> {
            val seen = HashMap<Pair<String, String?>, Int>()
            val keep = BooleanArray(oldestFirst.size)
            for (index in oldestFirst.indices.reversed()) {
                val record = oldestFirst[index]
                val count = (seen[record.metric to record.name] ?: 0) + 1
                seen[record.metric to record.name] = count
                keep[index] = count <= MAX_SAMPLES
            }
            return oldestFirst.filterIndexed { index, _ -> keep[index] }
        }

        fun viewOf(oldestFirst: List<LaunchRecord>): Map<LaunchMetric, List<LaunchSample>> {
            val byMetric = oldestFirst.asReversed().groupBy { it.shownAs() }
            return LaunchMetric.entries.associateWith { metric ->
                byMetric[metric].orEmpty().map { LaunchSample(metric, it.durationMs, it.timestampMillis) }
            }
        }
    }
}
