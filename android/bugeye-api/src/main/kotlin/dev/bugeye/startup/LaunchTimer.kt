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
 * Best-effort launch timing, not a benchmark. Call [install] first thing in `Application.onCreate`.
 * Cold, warm and hot starts are inferred, since no public API exists below Android 15.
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

    /** Starts tracking cold, warm and hot starts of [launcherActivity]. */
    @JvmStatic
    public fun install(application: Application, launcherActivity: Class<out Activity>) {
        application.registerActivityLifecycleCallbacks(TrackerCallbacks(launcherActivity))
    }

    /** Also calls [Activity.reportFullyDrawn] for Play Console. */
    internal fun markFullyDrawn(activity: Activity?) {
        val metric = LaunchMetric.PRIMARY_CONTENT
        val shouldTime = firedMilestones.add(metric)
        val shouldReport = !reportedFullyDrawn
        if (!shouldTime && !shouldReport) return
        if (shouldReport) reportedFullyDrawn = true

        if (activity == null) {
            if (shouldTime) report(metric, SystemClock.elapsedRealtime() - processStartMark)
            return
        }
        firstFrameWaiter(activity) {
            if (shouldReport) activity.reportFullyDrawn()
            if (shouldTime) report(metric, SystemClock.elapsedRealtime() - processStartMark)
        }
    }

    private fun report(metric: LaunchMetric, durationMillis: Long) {
        if (durationMillis < 0 || !Bugeye.isInstalled) return
        Bugeye.recordLaunchSample(metric, durationMillis)
    }

    @Volatile
    internal var firstFrameWaiter: (Activity, () -> Unit) -> Unit = ::awaitFirstFrame

    internal fun resetForTest() {
        reportedFullyDrawn = false
        firedMilestones.clear()
        firstFrameWaiter = ::awaitFirstFrame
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
            },
        )
    }

    internal class TrackerCallbacks(private val launcherActivity: Class<out Activity>) :
        Application.ActivityLifecycleCallbacks {

        private class Start(val metric: LaunchMetric, val mark: Long)

        private val starting = HashMap<Activity, Start>()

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
            // The decor view is touched on resume: the host may still change its window in onCreate.
            starting[activity] = Start(metric, startMark)
        }

        override fun onActivityResumed(activity: Activity) {
            val start = starting.remove(activity) ?: return
            runCatching {
                firstFrameWaiter(activity) { report(start.metric, SystemClock.elapsedRealtime() - start.mark) }
            }
        }

        override fun onActivityStarted(activity: Activity) {
            if (!activity.isLauncher() || !wasStopped) return
            wasStopped = false
            val startMark = SystemClock.elapsedRealtime()
            runCatching {
                firstFrameWaiter(activity) {
                    report(LaunchMetric.HOT_START, SystemClock.elapsedRealtime() - startMark)
                }
            }
        }

        override fun onActivityStopped(activity: Activity) {
            if (activity.isLauncher()) wasStopped = true
        }

        override fun onActivityDestroyed(activity: Activity) {
            starting.remove(activity)
        }

        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    }
}
