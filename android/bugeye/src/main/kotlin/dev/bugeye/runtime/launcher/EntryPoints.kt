package dev.bugeye.runtime.launcher

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import dev.bugeye.BugeyeConfig
import dev.bugeye.runtime.core.BugeyeHub

/**
 * Every way into the tools besides calling `Bugeye.open`: the notification, the launcher shortcut,
 * shake and the floating bubble. Each follows its flag in [BugeyeConfig] and can be switched on or
 * off while the app runs. Foreground tracking uses plain activity lifecycle callbacks.
 */
internal class EntryPoints(private val application: Application) : Application.ActivityLifecycleCallbacks {

    private val main = Handler(Looper.getMainLooper())
    private val shake = ShakeTrigger(application, ::onShake)
    private val bubble = FloatingBubble(application, onOpen = { open(it) })

    private var config = BugeyeConfig()
    private var startedCount = 0
    private val resumed = LinkedHashSet<Activity>()
    private var registered = false

    /** Begins tracking activities and applies [initial]. */
    fun start(initial: BugeyeConfig) {
        onMain {
            if (!registered) {
                registered = true
                application.registerActivityLifecycleCallbacks(this)
            }
            applyNow(initial)
        }
    }

    /** Applies a changed configuration: adds or removes each entry point as needed. */
    fun apply(updated: BugeyeConfig) = onMain { applyNow(updated) }

    /** Puts the notification up if it is wanted, e.g. right after the user grants the permission. */
    fun refreshNotification() = onMain {
        if (config.showNotification) postNotification()
    }

    // Notification and shortcut calls are binder calls, kept off the main thread.
    private fun postNotification() = EntryIo.run {
        LauncherNotification.createChannel(application)
        LauncherNotification.post(application)
    }

    private fun applyNow(updated: BugeyeConfig) {
        val previous = config
        config = updated

        if (updated.showNotification) postNotification() else EntryIo.run { LauncherNotification.cancel(application) }

        if (updated.addAppShortcut) {
            EntryIo.run { AppShortcut.add(application) }
        } else if (previous.addAppShortcut) {
            EntryIo.run { AppShortcut.remove(application) }
        }

        if (updated.openOnShake && startedCount > 0) shake.start() else shake.stop()

        if (updated.showBubble) resumed.forEach(bubble::show) else bubble.hide()
    }

    private fun onShake() {
        val front = resumed.lastOrNull()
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

    override fun onActivityStarted(activity: Activity) {
        startedCount++
        if (startedCount == 1) {
            if (config.openOnShake) shake.start()
            // Android 14 lets users dismiss ongoing notifications; restore it on return.
            if (config.showNotification) EntryIo.run { LauncherNotification.repostIfMissing(application) }
        }
    }

    override fun onActivityStopped(activity: Activity) {
        startedCount = (startedCount - 1).coerceAtLeast(0)
        if (startedCount == 0) shake.stop()
    }

    override fun onActivityResumed(activity: Activity) {
        resumed.remove(activity)
        resumed.add(activity)
        if (config.showBubble) bubble.show(activity)
    }

    override fun onActivityPaused(activity: Activity) {
        resumed.remove(activity)
        bubble.hide(activity)
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
