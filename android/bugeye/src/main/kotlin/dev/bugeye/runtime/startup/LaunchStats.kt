package dev.bugeye.runtime.startup

import android.content.Context
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import dev.bugeye.startup.LaunchMetric
import dev.bugeye.startup.LaunchSample

/**
 * Rolling last-6-samples-per-metric history for the launch stats screen, persisted as a
 * single small JSON file so the numbers survive across app restarts — unlike the session-only
 * network/analytics stores, a metric like cold-start time is only ever measured once per process,
 * so without disk persistence there would be nothing to compare across launches.
 */
internal class LaunchStats(context: Context) {

    private val file = File(context.filesDir, FILE_NAME)
    private val lock = Any()

    private val _samples = MutableStateFlow(load())
    val samples: StateFlow<Map<LaunchMetric, List<LaunchSample>>> =
        _samples.asStateFlow()

    fun add(record: LaunchSample) {
        synchronized(lock) {
            val current = _samples.value
            val updatedForMetric =
                (listOf(record) + current[record.metric].orEmpty()).take(MAX_SAMPLES)
            val updated = current + (record.metric to updatedForMetric)
            _samples.value = updated
            runCatching { file.writeText(updated.toJson().toString()) }
        }
    }

    fun clear() {
        synchronized(lock) {
            _samples.value = LaunchMetric.entries.associateWith { emptyList() }
            runCatching { file.delete() }
        }
    }

    private fun load(): Map<LaunchMetric, List<LaunchSample>> = runCatching {
        if (!file.exists()) return@runCatching emptyDefaults()
        val json = JSONObject(file.readText())
        LaunchMetric.entries.associateWith { metric ->
            val array = json.optJSONArray(metric.name) ?: JSONArray()
            (0 until array.length()).mapNotNull { index ->
                runCatching {
                    val obj = array.getJSONObject(index)
                    LaunchSample(
                        metric = metric,
                        durationMillis = obj.getLong("durationMillis"),
                        timestampMillis = obj.getLong("timestampMillis"),
                    )
                }.getOrNull()
            }
        }
    }.getOrDefault(emptyDefaults())

    private fun emptyDefaults(): Map<LaunchMetric, List<LaunchSample>> =
        LaunchMetric.entries.associateWith { emptyList() }

    private fun Map<LaunchMetric, List<LaunchSample>>.toJson(): JSONObject =
        JSONObject().apply {
            forEach { (metric, records) ->
                put(
                    metric.name,
                    JSONArray().apply {
                        records.forEach { record ->
                            put(
                                JSONObject().apply {
                                    put("durationMillis", record.durationMillis)
                                    put("timestampMillis", record.timestampMillis)
                                }
                            )
                        }
                    }
                )
            }
        }

    private companion object {
        const val FILE_NAME = "bugeye_launch_stats.json"
        const val MAX_SAMPLES = 11
    }
}
