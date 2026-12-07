package dev.bugeye.runtime.perf

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/** CPU as a share of one core, so it can pass 100, from `/proc/self/stat` deltas. */
internal class CpuMeter(
    private val ticksPerSecond: Long,
    private val readTicks: () -> Long?,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private var lastTicks = -1L
    private var lastAt = 0L

    fun reset() {
        lastTicks = -1L
    }

    /** Null on the first reading, which only sets the baseline. */
    fun sample(): Float? {
        val ticks = readTicks() ?: return null
        val at = nanoTime()
        val previousTicks = lastTicks
        val seconds = (at - lastAt) / 1e9
        lastTicks = ticks
        lastAt = at
        if (previousTicks < 0 || seconds <= 0) return null
        return ((ticks - previousTicks).toDouble() / ticksPerSecond / seconds * 100).toFloat()
    }

    companion object {
        /** utime and stime are fields 14 and 15. The name in field 2 may hold spaces, so start after its ")". */
        fun parseTicks(stat: String): Long? {
            val rest = stat.substringAfterLast(')', "").trim().split(' ')
            val user = rest.getOrNull(UTIME)?.toLongOrNull() ?: return null
            val system = rest.getOrNull(STIME)?.toLongOrNull() ?: return null
            return user + system
        }

        // Indexes counted from field 3, the state.
        private const val UTIME = 11
        private const val STIME = 12
    }
}

/** Frames per second over whole seconds of Choreographer frame times. */
internal class FrameMeter {
    private var frames = 0
    private var since = -1L

    fun reset() {
        frames = 0
        since = -1L
    }

    /** A reading each time a full second has passed since the last one, else null. */
    fun onFrame(frameTimeNanos: Long): Int? {
        if (since < 0) {
            since = frameTimeNanos
            return null
        }
        frames++
        val elapsed = frameTimeNanos - since
        if (elapsed < WINDOW_NANOS) return null
        val fps = Math.round(frames * 1e9 / elapsed).toInt()
        frames = 0
        since = frameTimeNanos
        return fps
    }

    private companion object {
        const val WINDOW_NANOS = 1_000_000_000L
    }
}

/**
 * A fixed window of readings. The chart reads [version] inside its draw block, so a new reading redraws
 * the chart and nothing else.
 */
internal class Series(val capacity: Int) {
    private val values = FloatArray(capacity)
    private var count = 0
    private var next = 0

    var version by mutableIntStateOf(0)
        private set

    var peak by mutableFloatStateOf(0f)
        private set

    /** The smallest reading in the window. */
    var low by mutableFloatStateOf(0f)
        private set

    val size: Int get() = count

    /** Oldest first. */
    operator fun get(index: Int): Float = values[(next - count + index + capacity) % capacity]

    /** Main thread, the same one the chart draws on. */
    fun add(value: Float) {
        values[next] = value
        next = (next + 1) % capacity
        if (count < capacity) count++
        var top = values[(next - count + capacity) % capacity]
        var bottom = top
        for (i in 0 until count) {
            top = maxOf(top, values[i])
            bottom = minOf(bottom, values[i])
        }
        peak = top
        low = bottom
        version++
    }
}

/** The y-range a chart draws: [floor] at the bottom edge and [ceiling] at the top. */
internal class ChartAxis(val floor: Float, val ceiling: Float) {
    fun fraction(value: Float): Float = ((value - floor) / (ceiling - floor)).coerceIn(0f, 1f)

    companion object {
        /**
         * Fits the visible data with a margin. [zeroBased] charts (CPU) start at 0; others start a margin
         * under the lowest reading so a steady line sits mid-chart. [minSpan] stops noise filling the height.
         */
        fun fit(low: Float, high: Float, zeroBased: Boolean, minSpan: Float): ChartAxis {
            val span = maxOf(high - low, 0f)
            val margin = maxOf(span * MARGIN, minSpan * 0.25f)
            val floor = if (zeroBased) 0f else maxOf(0f, low - margin)
            val ceiling = maxOf(high + margin, floor + minSpan)
            return ChartAxis(floor, ceiling)
        }

        private const val MARGIN = 0.15f
    }
}
