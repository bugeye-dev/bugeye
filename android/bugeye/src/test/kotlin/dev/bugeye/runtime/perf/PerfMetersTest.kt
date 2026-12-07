package dev.bugeye.runtime.perf

import dev.bugeye.runtime.crashes.CrashKind
import dev.bugeye.runtime.crashes.CrashRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PerfMetersTest {

    @Test
    fun parsesUserAndSystemTicksEvenWhenTheNameHasSpaces() {
        val stat = "1234 (my app (x)) S 1 1 0 0 -1 4194560 100 0 0 0 150 50 0 0 20 0 30 0 1 2 3"
        assertEquals(200L, CpuMeter.parseTicks(stat))
        assertNull(CpuMeter.parseTicks("garbage"))
    }

    @Test
    fun cpuIsTheTickDeltaOverWallTimeAsAShareOfOneCore() {
        var ticks = 100L
        var clock = 0L
        val meter = CpuMeter(100, { ticks }, { clock })
        assertNull(meter.sample())
        ticks += 150
        clock += 2_000_000_000L
        assertEquals(75f, meter.sample()!!, 0.01f)
        ticks += 400
        clock += 2_000_000_000L
        assertEquals(200f, meter.sample()!!, 0.01f)
    }

    @Test
    fun resettingTheCpuMeterDropsTheStaleBaseline() {
        var ticks = 0L
        var clock = 0L
        val meter = CpuMeter(100, { ticks }, { clock })
        meter.sample()
        meter.reset()
        ticks = 5_000
        clock = 60_000_000_000L
        assertNull(meter.sample())
    }

    @Test
    fun fpsCountsFramesOverEachFullSecond() {
        val meter = FrameMeter()
        val readings = (0..60).map { meter.onFrame(5_000L + it * 1_000_000_000L / 60) }
        assertEquals(listOf(60), readings.filterNotNull())

        // A main thread stuck for three seconds shows as one frame over them.
        assertEquals(0, meter.onFrame(1_000_005_000L + 3_000_000_000L))

        meter.reset()
        assertNull(meter.onFrame(0L))
        assertNull(meter.onFrame(16_666_667L))
    }

    @Test
    fun aSeriesKeepsTheNewestReadingsOldestFirstAndTracksThePeak() {
        val series = Series(3)
        listOf(9f, 1f, 2f, 3f).forEach(series::add)
        assertEquals(3, series.size)
        assertEquals(listOf(1f, 2f, 3f), (0 until series.size).map { series[it] })
        assertEquals(3f, series.peak, 0f)
        assertEquals(4, series.version)
    }

    @Test
    fun aSeriesTracksItsLowestReading() {
        val series = Series(3)
        listOf(500f, 520f, 510f, 530f).forEach(series::add)
        assertEquals(510f, series.low, 0f)
        assertEquals(530f, series.peak, 0f)
    }

    @Test
    fun aMemoryAxisHugsTheDataInsteadOfStartingAtZero() {
        val axis = ChartAxis.fit(low = 500f, high = 520f, zeroBased = false, minSpan = 20f)
        assertTrue(axis.floor in 480f..500f)
        assertTrue(axis.ceiling in 520f..545f)
        assertTrue(axis.fraction(510f) in 0.3f..0.7f)
    }

    @Test
    fun aCpuAxisStartsAtZeroAndANoisyFlatLineStaysFlat() {
        val axis = ChartAxis.fit(low = 1f, high = 3f, zeroBased = true, minSpan = 10f)
        assertEquals(0f, axis.floor, 0f)
        assertEquals(10f, axis.ceiling, 0.01f)
        assertTrue(axis.fraction(3f) < 0.4f)
    }

    @Test
    fun theBadgeCountsOnlyFreezesAndExitsNewerThanTheLastLook() {
        fun record(kind: CrashKind, at: Long) = CrashRecord(kind, "T", null, null, null, timestampMillis = at)
        val records = listOf(
            record(CrashKind.HANG, 100),
            record(CrashKind.ABNORMAL_EXIT, 200),
            record(CrashKind.HANDLED_ERROR, 300),
            record(CrashKind.UNCAUGHT, 300),
            record(CrashKind.HANG, 50),
        )
        assertEquals(2, PerfAttention.unseen(records, seenAt = 60))
        assertEquals(0, PerfAttention.unseen(records, seenAt = 200))
    }

    @Test
    fun theBadgeSkipsFreezesUnderTheFrozenFrameLine() {
        fun freeze(ms: Long?) = CrashRecord(
            CrashKind.HANG,
            "T",
            null,
            null,
            null,
            details = ms?.let { mapOf("duration-ms" to it.toString()) } ?: emptyMap(),
            timestampMillis = 100,
        )
        val records = listOf(freeze(300), freeze(699), freeze(700), freeze(2_000), freeze(null))
        assertEquals(3, PerfAttention.unseen(records, seenAt = 0))
    }

    @Test
    fun markingSeenAdvancesOnlyForwardAndPersists() {
        var clock = 10L
        val saved = mutableListOf<Long>()
        val attention = PerfAttention(5, { saved += it }, { clock })
        attention.markSeen()
        clock = 8
        attention.markSeen()
        assertEquals(10L, attention.seenAt.value)
        assertEquals(listOf(10L), saved)
    }
}
