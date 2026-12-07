package dev.bugeye.runtime.perf

import android.view.Choreographer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

internal class HostFrameRateTest {

    private val pending = ArrayList<Choreographer.FrameCallback>()
    private val rate = HostFrameRate(post = { pending += it }, remove = { pending -= it })
    private var clock = 0L

    /** Runs [count] vsyncs [interval] apart, as Choreographer would while anything is posted. */
    private fun frames(count: Int, interval: Long = 1_000_000_000L / 60) = repeat(count) {
        clock += interval
        val due = pending.toList()
        pending.clear()
        due.forEach { it.doFrame(clock) }
    }

    @Test
    fun nothingIsMeasuredUntilTheAppHasBeenInFront() {
        frames(120)
        assertNull(rate.last)
        assertEquals(0, pending.size)
    }

    @Test
    fun theReadingFreezesWhileBugeyeIsInFront() {
        rate.setActive(true)
        frames(130)
        assertEquals(60, rate.last)

        // Bugeye's screen comes in front and runs slowly; the app's reading stays as it was.
        rate.setActive(false)
        frames(200, interval = 1_000_000_000L / 20)
        assertEquals(60, rate.last)
        assertEquals(0, pending.size)

        rate.setActive(true)
        frames(70, interval = 1_000_000_000L / 30)
        assertEquals(30, rate.last)
    }
}
