package dev.bugeye.runtime.perf

import android.view.Choreographer

/**
 * The app's frame rate, counted only while the app itself is in front, so Bugeye never measures its own
 * screens. Main thread only.
 */
internal class HostFrameRate(
    private val post: (Choreographer.FrameCallback) -> Unit = { Choreographer.getInstance().postFrameCallback(it) },
    private val remove: (Choreographer.FrameCallback) -> Unit = { Choreographer.getInstance().removeFrameCallback(it) },
) {
    private val meter = FrameMeter()
    private var running = false

    /** The last full second measured over the app, kept as it was while Bugeye is open; null until one is. */
    var last: Int? = null
        internal set

    private val callback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            meter.onFrame(frameTimeNanos)?.let { last = it }
            post(this)
        }
    }

    fun setActive(active: Boolean) {
        if (active == running) return
        running = active
        if (active) {
            meter.reset()
            post(callback)
        } else {
            // The part-second before Bugeye came in front is dropped, so the reading is the app's alone.
            remove(callback)
        }
    }
}
