package dev.bugeye.runtime.perf

import android.os.Debug
import android.system.Os
import android.system.OsConstants
import android.view.Choreographer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class PerfNow(
    val cpuPercent: Float?,
    val memoryMb: Float,
    val peakMemoryMb: Float,
    val heapUsedMb: Float,
    val heapMaxMb: Float,
    val fps: Int?,
)

/** What one pass reads off the main thread. */
internal class PerfReading(val cpuPercent: Float?, val memoryMb: Float, val heapUsedMb: Float, val heapMaxMb: Float)

/**
 * Samples once a second, and only between [start] and [stop]. Reads run off the main thread. Results
 * are applied on main, one state per gauge group, so a reading never recomposes the whole screen.
 */
internal class PerfMonitor(
    private val read: () -> PerfReading = SystemReader()::read,
    private val frames: FrameMeter = FrameMeter(),
) {
    val cpu = Series(HISTORY)
    val memory = Series(HISTORY)

    var now: PerfNow? by mutableStateOf(null)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var peakMemory = 0f

    /** Main thread. */
    fun start() {
        if (job != null) return
        job = scope.launch {
            val choreographer = Choreographer.getInstance()
            val callback = object : Choreographer.FrameCallback {
                override fun doFrame(frameTimeNanos: Long) {
                    frames.onFrame()
                    choreographer.postFrameCallback(this)
                }
            }
            frames.reset()
            choreographer.postFrameCallback(callback)
            try {
                while (isActive) {
                    val reading = withContext(Dispatchers.Default) { read() }
                    publish(reading, frames.fps())
                    delay(INTERVAL_MS)
                }
            } finally {
                choreographer.removeFrameCallback(callback)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    internal fun publish(reading: PerfReading, fps: Int?) {
        peakMemory = maxOf(peakMemory, reading.memoryMb)
        reading.cpuPercent?.let(cpu::add)
        memory.add(reading.memoryMb)
        now = PerfNow(
            reading.cpuPercent,
            reading.memoryMb,
            peakMemory,
            reading.heapUsedMb,
            reading.heapMaxMb,
            fps,
        )
    }

    /** The CPU baseline lives here, since a gap between visits would otherwise read as one long average. */
    private class SystemReader {
        private val cpu = CpuMeter(ticksPerSecond(), ::readTicks)
        private val info = Debug.MemoryInfo()

        fun read(): PerfReading {
            Debug.getMemoryInfo(info)
            val runtime = Runtime.getRuntime()
            return PerfReading(
                cpuPercent = cpu.sample(),
                memoryMb = info.totalPss / KB_PER_MB,
                heapUsedMb = (runtime.totalMemory() - runtime.freeMemory()) / BYTES_PER_MB,
                heapMaxMb = runtime.maxMemory() / BYTES_PER_MB,
            )
        }

        private fun readTicks(): Long? =
            runCatching { CpuMeter.parseTicks(File("/proc/self/stat").readText()) }.getOrNull()

        private fun ticksPerSecond(): Long =
            runCatching { Os.sysconf(OsConstants._SC_CLK_TCK) }.getOrDefault(0L).takeIf { it > 0 } ?: 100L
    }

    companion object {
        const val HISTORY = 120
        const val INTERVAL_MS = 1_000L
        private const val KB_PER_MB = 1024f
        private const val BYTES_PER_MB = 1_048_576f
    }
}
