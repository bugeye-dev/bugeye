package dev.bugeye.runtime.screenshots

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.bugeye.runtime.perf.PerfContent
import dev.bugeye.runtime.perf.PerfMonitor
import dev.bugeye.runtime.perf.PerfReading
import org.junit.Test

internal class PerfScreenshotTest : ScreenshotTest() {

    /** A monitor that was fed fixed readings and never started, so nothing samples the test JVM. */
    private fun monitor(): PerfMonitor {
        val monitor = PerfMonitor(read = { PerfReading(0f, 0f, 0f, 0f) })
        (0 until 60).forEach { i ->
            val wave = (i % 12) / 12f
            monitor.publish(PerfReading(18f + wave * 30f, 212f + wave * 14f, 96f + wave * 10f, 256f))
        }
        return monitor
    }

    private fun screen(records: List<dev.bugeye.runtime.crashes.CrashRecord>) =
        show("Performance") { PerfContent(monitor(), hostFps = 58, records, onSelect = {}) }

    @Test
    fun withFreezes() {
        screen(ScreenshotData.freezes() + ScreenshotData.crashes())
        capture("performance-freezes")
    }

    @Test
    fun withShortFreezesOpened() {
        screen(ScreenshotData.freezes())
        scrollToEnd()
        rule.onNodeWithText("Short freezes (2)").performClick()
        scrollToEnd()
        capture("performance-short-freezes")
    }
}
