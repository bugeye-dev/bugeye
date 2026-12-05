package dev.bugeye.runtime.startup

import dev.bugeye.runtime.persist.FileOps
import dev.bugeye.runtime.persist.LiveFileOps
import dev.bugeye.runtime.persist.ReadOnlyReason
import dev.bugeye.runtime.persist.SpecFile
import dev.bugeye.runtime.persist.StorageDir
import dev.bugeye.runtime.persist.settle
import dev.bugeye.startup.LaunchMetric
import dev.bugeye.runtime.startup.LaunchSample
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LaunchStatsTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val file get() = File(folder.root, "launch-stats.json")
    private fun stats() = LaunchStats(StorageDir { folder.root }, coalesceMs = 0)

    @Test
    fun samplesAreAFlatOldestFirstListUsingTheSpecMetricNames() {
        val stats = stats()
        stats.add(LaunchSample(LaunchMetric.COLD_START, 1200, 10))
        stats.add(LaunchSample(LaunchMetric.PRIMARY_CONTENT, 1900, 11))
        stats.add(LaunchSample(LaunchMetric.SECONDARY_CONTENT, 2400, 12))
        stats.add(LaunchSample(LaunchMetric.WARM_START, 600, 13))
        stats.add(LaunchSample(LaunchMetric.HOT_START, 100, 14))
        settle()
        val samples = JSONObject(file.readText()).getJSONArray("samples")
        val list = (0 until samples.length()).map { samples.getJSONObject(it) }
        assertEquals(listOf("coldStart", "fullyDrawn", "milestone", "warmStart", "hotStart"), list.map { it.getString("metric") })
        assertEquals("secondaryContent", list[2].getString("name"))
        assertFalse(list[0].has("name"))
        assertEquals(listOf(10L, 11L, 12L, 13L, 14L), list.map { it.getLong("timestamp") })
        assertEquals(1200L, list[0].getLong("durationMs"))
    }

    @Test
    fun theNewestElevenPerMetricAreKeptAndShownNewestFirst() {
        val stats = stats()
        repeat(15) { stats.add(LaunchSample(LaunchMetric.COLD_START, it * 10L, it.toLong())) }
        stats.add(LaunchSample(LaunchMetric.HOT_START, 5, 100))
        settle()
        val view = stats.samples.value.getValue(LaunchMetric.COLD_START)
        assertEquals(11, view.size)
        assertEquals(140L, view.first().durationMillis)
        assertEquals(40L, view.last().durationMillis)

        val relaunched = stats()
        settle()
        assertEquals(view, relaunched.samples.value.getValue(LaunchMetric.COLD_START))
        assertEquals(1, relaunched.samples.value.getValue(LaunchMetric.HOT_START).size)
    }

    @Test
    fun clearDeletesTheFile() {
        val stats = stats()
        stats.add(LaunchSample(LaunchMetric.COLD_START, 1, 1))
        settle()
        stats.clear()
        settle()
        assertFalse(file.exists())
        assertEquals(emptyList<LaunchSample>(), stats.samples.value.getValue(LaunchMetric.COLD_START))
    }

    @Test
    fun samplesTakenBeforeTheLoadFinishedStayAfterTheLoadedOnes() {
        File(folder.root, "launch-stats.json").writeText(
            """{"format":"bugeye/launch-stats","version":1,"samples":[{"metric":"coldStart","durationMs":900,"timestamp":1,"prewarmed":true}]}""",
        )
        val stats = stats()
        stats.add(LaunchSample(LaunchMetric.COLD_START, 800, 2))
        settle()
        assertEquals(listOf(800L, 900L), stats.samples.value.getValue(LaunchMetric.COLD_START).map { it.durationMillis })
        // The flag the screen does not show is kept on disk.
        assertEquals(true, JSONObject(file.readText()).getJSONArray("samples").getJSONObject(0).getBoolean("prewarmed"))
    }

    // ---- Write load, not understood ----

    private class CountingOps : FileOps {
        val replaces = AtomicInteger()
        override fun writeTemp(data: ByteArray, temp: File) = LiveFileOps.writeTemp(data, temp)
        override fun replace(temp: File, target: File) {
            replaces.incrementAndGet()
            LiveFileOps.replace(temp, target)
        }
    }

    @Test
    fun aThousandSamplesAreAHandfulOfWrites() {
        val ops = CountingOps()
        val stats = LaunchStats(StorageDir { folder.root }, newFile = { SpecFile(it, LaunchStats.FORMAT, ops) })
        repeat(1_000) { stats.add(LaunchSample(LaunchMetric.HOT_START, 100L + it, 1_000L + it)) }
        stats.flush()
        settle()
        assertTrue("${ops.replaces.get()} writes", ops.replaces.get() in 1..3)
        val samples = JSONObject(file.readText()).getJSONArray("samples")
        assertEquals(LaunchStats.MAX_SAMPLES, samples.length())
        assertEquals(1_099L, samples.getJSONObject(samples.length() - 1).getLong("durationMs"))
        // The screen sees every sample at once, not after the write.
        assertEquals(LaunchStats.MAX_SAMPLES, stats.samples.value.getValue(LaunchMetric.HOT_START).size)
    }

    @Test
    fun anUnknownMetricKeepsTheFileAsItIsAndShowsTheNotice() {
        val text = """{"format":"bugeye/launch-stats","version":1,"samples":[{"metric":"coldStart","durationMs":5,"timestamp":1},{"metric":"gpuWarmup","durationMs":7,"timestamp":2}]}"""
        file.writeText(text)
        val stats = stats()
        settle()
        assertEquals(1, stats.samples.value.getValue(LaunchMetric.COLD_START).size)
        assertEquals(ReadOnlyReason.UNKNOWN_CONTENT, stats.readOnlyReason.value)
        stats.add(LaunchSample(LaunchMetric.WARM_START, 1, 3))
        stats.flush()
        settle()
        assertEquals(text, file.readText())
        assertEquals(1, stats.samples.value.getValue(LaunchMetric.WARM_START).size)
    }
}
