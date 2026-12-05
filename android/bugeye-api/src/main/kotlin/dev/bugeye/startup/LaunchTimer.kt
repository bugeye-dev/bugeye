package dev.bugeye.startup

import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.view.ViewTreeObserver
import dev.bugeye.Bugeye

/**
 * Best-effort, in-process launch timing for the Launch stats screen. It is not a certified
 * benchmark (that is Macrobenchmark's job), just enough signal to compare before and after on a
 * real device.
 *
 * Cold, warm and hot have no public API below Android 15, so they are inferred: the first
 * creation of the launcher activity in this process is cold, a later one is warm (activity
 * recreated, process retained), and a start reached without onCreate (backgrounded then
 * foregrounded) is hot.
 *
 * Call [install] as the very first line of `Application.onCreate()` so the process-start mark is
 * as early as possible.
 */
public object LaunchTimer {

    private val processStartMark: Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            Process.getStartElapsedRealtime()
        } else {
            SystemClock.elapsedRealtime()
        }

    private var launcherEverCreated = false
    private var wasStopped = false
    private val firedMilestones = mutableSetOf<LaunchMetric>()
    private var reportedFullyDrawn = false

    /**
     * Starts tracking cold, warm and hot starts of [launcherActivity], the activity users land in
     * when they open the app.
     */
    public fun install(application: Application, launcherActivity: Class<out Activity>) {
        application.registerActivityLifecycleCallbacks(TrackerCallbacks(launcherActivity))
    }

    /**
     * Call when a screen worth timing has landed on screen. Timed on the next drawn frame rather
     * than at composition, matching how cold, warm and hot are measured.
     *
     * [contentLoaded] keeps the two halves apart: the Bugeye timing is always recorded, but
     * [Activity.reportFullyDrawn] (which Play Console reads as "time to full display") is only
     * called when real content is up, never for an empty or error state.
     */
    public fun markFullyDrawn(
        activity: Activity?,
        metric: LaunchMetric = LaunchMetric.PRIMARY_CONTENT,
        contentLoaded: Boolean = true,
    ) {
        val shouldTime = firedMilestones.add(metric)
        val shouldReport = contentLoaded && !reportedFullyDrawn
        if (!shouldTime && !shouldReport) return
        if (shouldReport) reportedFullyDrawn = true

        if (activity == null) {
            if (shouldTime) report(metric, SystemClock.elapsedRealtime() - processStartMark)
            return
        }
        awaitFirstFrame(activity) {
            if (shouldReport) activity.reportFullyDrawn()
            if (shouldTime) report(metric, SystemClock.elapsedRealtime() - processStartMark)
        }
    }

    private fun report(metric: LaunchMetric, durationMillis: Long) {
        if (durationMillis < 0 || !Bugeye.isInstalled) return
        Bugeye.recordLaunchSample(
            LaunchSample(
                metric = metric,
                durationMillis = durationMillis,
                timestampMillis = System.currentTimeMillis(),
            )
        )
    }

    private fun awaitFirstFrame(activity: Activity, onFrame: () -> Unit) {
        val decorView = activity.window.decorView
        decorView.viewTreeObserver.addOnPreDrawListener(
            object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    decorView.viewTreeObserver.removeOnPreDrawListener(this)
                    onFrame()
                    return true
                }
            }
        )
    }

    private class TrackerCallbacks(
        private val launcherActivity: Class<out Activity>,
    ) : Application.ActivityLifecycleCallbacks {

        private fun Activity.isLauncher() = launcherActivity.isInstance(this)

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
            if (!activity.isLauncher()) return
            val metric: LaunchMetric
            val startMark: Long
            if (!launcherEverCreated) {
                launcherEverCreated = true
                metric = LaunchMetric.COLD_START
                startMark = processStartMark
            } else {
                metric = LaunchMetric.WARM_START
                startMark = SystemClock.elapsedRealtime()
            }
            awaitFirstFrame(activity) { report(metric, SystemClock.elapsedRealtime() - startMark) }
        }

        override fun onActivityStarted(activity: Activity) {
            if (!activity.isLauncher() || !wasStopped) return
            wasStopped = false
            val startMark = SystemClock.elapsedRealtime()
            awaitFirstFrame(activity) {
                report(LaunchMetric.HOT_START, SystemClock.elapsedRealtime() - startMark)
            }
        }

        override fun onActivityStopped(activity: Activity) {
            if (activity.isLauncher()) wasStopped = true
        }

        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }
}
