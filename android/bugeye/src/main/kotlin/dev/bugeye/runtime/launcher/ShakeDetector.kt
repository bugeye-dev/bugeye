package dev.bugeye.runtime.launcher

import kotlin.math.sqrt

/**
 * Turns raw accelerometer samples into "the user shook the device" events.
 *
 * A shake is [requiredSpikes] separate spikes of acceleration above [thresholdG] (gravity
 * included, so a resting device reads about 1 g) inside [windowMs]. After a shake is reported,
 * further samples are ignored for [debounceMs]. Pure arithmetic with an injected clock, so it is
 * unit tested without a device.
 */
internal class ShakeDetector(
    private val thresholdG: Float = DEFAULT_THRESHOLD_G,
    private val requiredSpikes: Int = DEFAULT_REQUIRED_SPIKES,
    private val windowMs: Long = DEFAULT_WINDOW_MS,
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
) {
    private val spikeTimes = LongArray(requiredSpikes)
    private var spikeCount = 0
    private var wasAbove = false
    private var mutedUntil = Long.MIN_VALUE

    /** Feeds one sample in m/s^2. Returns true when this sample completes a shake. */
    fun onSample(x: Float, y: Float, z: Float, timeMs: Long): Boolean {
        if (timeMs < mutedUntil) return false
        val gForce = sqrt(x * x + y * y + z * z) / GRAVITY
        val above = gForce > thresholdG
        val risingEdge = above && !wasAbove
        wasAbove = above
        if (!risingEdge) return false

        // Keep only spikes still inside the window, then add this one.
        var kept = 0
        for (i in 0 until spikeCount) {
            if (timeMs - spikeTimes[i] <= windowMs) spikeTimes[kept++] = spikeTimes[i]
        }
        spikeCount = kept
        if (spikeCount == requiredSpikes) {
            for (i in 1 until requiredSpikes) spikeTimes[i - 1] = spikeTimes[i]
            spikeCount--
        }
        spikeTimes[spikeCount++] = timeMs

        if (spikeCount < requiredSpikes) return false
        val until = timeMs + debounceMs
        reset()
        mutedUntil = until
        return true
    }

    /** Forgets everything seen so far, e.g. when the sensor is unregistered. */
    fun reset() {
        spikeCount = 0
        wasAbove = false
        mutedUntil = Long.MIN_VALUE
    }

    companion object {
        const val GRAVITY = 9.80665f
        const val DEFAULT_THRESHOLD_G = 2.7f
        const val DEFAULT_REQUIRED_SPIKES = 2
        const val DEFAULT_WINDOW_MS = 1_000L
        const val DEFAULT_DEBOUNCE_MS = 2_000L
    }
}
