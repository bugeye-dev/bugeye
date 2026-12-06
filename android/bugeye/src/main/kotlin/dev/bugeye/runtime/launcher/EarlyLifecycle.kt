package dev.bugeye.runtime.launcher

import android.app.Activity
import android.app.Application
import android.os.Bundle

/** What the activities did so far, kept so a late start can catch up. Main thread only. */
internal class LifecycleTally<A : Any> {
    private var started = 0
    private val resumed = LinkedHashSet<A>()

    fun onStarted() {
        started++
    }

    fun onStopped() {
        started = (started - 1).coerceAtLeast(0)
    }

    fun onResumed(activity: A) {
        resumed.remove(activity)
        resumed.add(activity)
    }

    fun onPaused(activity: A) {
        resumed.remove(activity)
    }

    val startedCount: Int get() = started
    val hasResumed: Boolean get() = resumed.isNotEmpty()

    fun replayInto(controller: EntryController<A>) {
        repeat(started) { controller.onStarted() }
        resumed.forEach(controller::onResumed)
    }
}

internal class EarlyState(val started: Int, val resumed: Boolean)

/**
 * The runtime starts from a posted message, which can run after the first activity has resumed.
 * This watches from process start so that activity still gets its bubble.
 */
internal object EarlyLifecycle : Application.ActivityLifecycleCallbacks {
    private val tally = LifecycleTally<Activity>()
    private var application: Application? = null

    fun attach(app: Application) {
        if (application != null) return
        application = app
        app.registerActivityLifecycleCallbacks(this)
    }

    /** Hands what was seen to [controller] and stops watching. Main thread only. */
    fun handOver(controller: EntryController<Activity>) {
        val app = application ?: return
        application = null
        app.unregisterActivityLifecycleCallbacks(this)
        tally.replayInto(controller)
    }

    /** What was seen before the hand-over, for other late starters. Main thread only. */
    fun snapshot() = EarlyState(tally.startedCount, tally.hasResumed)

    override fun onActivityStarted(activity: Activity) = tally.onStarted()
    override fun onActivityStopped(activity: Activity) = tally.onStopped()
    override fun onActivityResumed(activity: Activity) = tally.onResumed(activity)
    override fun onActivityPaused(activity: Activity) = tally.onPaused(activity)
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
