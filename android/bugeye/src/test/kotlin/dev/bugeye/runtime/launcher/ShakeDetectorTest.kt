package dev.bugeye.runtime.launcher

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShakeDetectorTest {

    private val g = ShakeDetector.GRAVITY

    /** One spike: a jolt of [strength] g then back to rest, starting at [t]. */
    private fun ShakeDetector.spike(t: Long, strength: Float = 4f): Boolean {
        val shook = onSample(strength * g, 0f, 0f, t)
        onSample(0f, 0f, g, t + 50)
        return shook
    }

    @Test
    fun restingDeviceNeverTriggers() {
        val detector = ShakeDetector()
        repeat(200) { assertFalse(detector.onSample(0f, 0f, g, it * 20L)) }
    }

    @Test
    fun oneSpikeIsNotAShake() {
        assertFalse(ShakeDetector().spike(0))
    }

    @Test
    fun twoSpikesInsideTheWindowAreAShake() {
        val detector = ShakeDetector()
        assertFalse(detector.spike(0))
        assertTrue(detector.spike(300))
    }

    @Test
    fun spikesBelowTheThresholdAreIgnored() {
        val detector = ShakeDetector()
        assertFalse(detector.spike(0, strength = 2.5f))
        assertFalse(detector.spike(300, strength = 2.5f))
    }

    @Test
    fun spikesFurtherApartThanTheWindowDoNotCombine() {
        val detector = ShakeDetector()
        assertFalse(detector.spike(0))
        assertFalse(detector.spike(1_500))
    }

    @Test
    fun aSustainedHighReadingIsOneSpike() {
        val detector = ShakeDetector()
        var fired = false
        for (t in 0L..400L step 20L) fired = fired || detector.onSample(4 * g, 0f, 0f, t)
        assertFalse(fired)
    }

    @Test
    fun debounceSuppressesImmediateRepeats() {
        val detector = ShakeDetector()
        detector.spike(0)
        assertTrue(detector.spike(300))
        assertFalse(detector.spike(600))
        assertFalse(detector.spike(900))
    }

    @Test
    fun shakesWorkAgainAfterTheDebounce() {
        val detector = ShakeDetector()
        detector.spike(0)
        assertTrue(detector.spike(300))
        detector.spike(3_000)
        assertTrue(detector.spike(3_300))
    }

    @Test
    fun magnitudeUsesAllAxes() {
        val detector = ShakeDetector()
        // 2.0 g on each of two axes is about 2.83 g in total, above the 2.7 g threshold.
        assertFalse(detector.onSample(2f * g, 2f * g, 0f, 0))
        detector.onSample(0f, 0f, g, 50)
        assertTrue(detector.onSample(2f * g, 2f * g, 0f, 300))
    }
}
