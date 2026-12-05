package dev.bugeye.runtime.launcher

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import dev.bugeye.BugeyeConfig
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.export.ExportLifecycle

/**
 * Every way into the tools besides calling `Bugeye.open`: the notification, the launcher shortcut,
 * shake and the floating bubble. Each follows its flag in [BugeyeConfig] and can be switched on or
 * off while the app runs. Foreground tracking uses plain activity lifecycle callbacks; when the
 * last started activity stops, [onBackground] runs (the coalescing stores flush). The decisions
 * live in [EntryController]; this class connects them to Android.
 */
internal class EntryPoints(
    private val application: Application,
    onBackground: () -> Unit = {},
) : Application.ActivityLifecycleCallbacks {

    private val main = Handler(Looper.getMainLooper())
    private val shake = ShakeTrigger(application, ::onShake)
    private val bubble = FloatingBubble(application, onOpen = { open(it) })
    private var registered = false

    private val controller = EntryController(
        actions = object : EntryActions<Activity> {
            // Notification and shortcut calls are binder calls, kept off the main thread.
            override fun postNotification() = EntryIo.run {
                LauncherNotification.createChannel(application)
                LauncherNotification.post(application)
            }

            override fun cancelNotification() = EntryIo.run { LauncherNotification.cancel(application) }
            override fun repostNotificationIfMissing() = EntryIo.run { LauncherNotification.repostIfMissing(application) }
            override fun addShortcut() = EntryIo.run { AppShortcut.add(application) }
            override fun removeShortcut() = EntryIo.run { AppShortcut.remove(application) }
            override fun startShake() = shake.start()
            override fun stopShake() = shake.stop()
            override fun showBubble(activity: Activity) = bubble.show(activity)
            override fun hideBubble(activity: Activity?) = bubble.hide(activity)
        },
        onBackground = onBackground,
    )

    /** Begins tracking activities and applies [initial]. */
    fun start(initial: BugeyeConfig) {
        onMain {
            if (!registered) {
                registered = true
                application.registerActivityLifecycleCallbacks(this)
            }
            controller.apply(initial)
        }
    }

    /** The activity currently in front, or null while none is resumed. Main thread. */
    val hostActivity: Activity? get() = controller.front

    /** Applies a changed configuration: adds or removes each entry point as needed. */
    fun apply(updated: BugeyeConfig) = onMain { controller.apply(updated) }

    /** Puts the notification up if it is wanted, e.g. right after the user grants the permission. */
    fun refreshNotification() = onMain { controller.refreshNotification() }

    private fun onShake() {
        val front = controller.front
        // Bugeye already in front, or nothing visible to open from: ignore.
        if (front == null || front is BugeyeHostActivity) return
        open(front)
    }

    private fun open(from: Activity) {
        BugeyeHub.instance?.open(from)
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    override fun onActivityStarted(activity: Activity) = controller.onStarted()
    override fun onActivityStopped(activity: Activity) {
        controller.onStopped()
        ExportLifecycle.onHostStopped(application)
    }
    override fun onActivityResumed(activity: Activity) = controller.onResumed(activity)
    override fun onActivityPaused(activity: Activity) = controller.onPaused(activity)

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
