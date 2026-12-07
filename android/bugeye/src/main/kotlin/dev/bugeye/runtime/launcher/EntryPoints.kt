package dev.bugeye.runtime.launcher

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import dev.bugeye.BugeyeConfig
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.export.ExportLifecycle

internal class EntryPoints(private val application: Application, onBackground: () -> Unit = {}) :
    Application.ActivityLifecycleCallbacks {

    private val main = Handler(Looper.getMainLooper())
    private val shake = ShakeTrigger(application, ::onShake)
    private val bubble =
        FloatingBubble(
            application,
            onOpen = { activity, view, position -> BugeyeHub.instance?.openFromBubble(activity, view, position) },
            onShow = { BugeyeHub.instance?.refreshAccent(it) },
        )
    private var registered = false

    private val controller = EntryController(
        actions = object : EntryActions<Activity> {
            // Binder calls, kept off the main thread.
            override fun postNotification() = EntryIo.run {
                LauncherNotification.createChannel(application)
                LauncherNotification.post(application)
            }

            override fun cancelNotification() = EntryIo.run { LauncherNotification.cancel(application) }
            override fun repostNotificationIfMissing() = EntryIo.run {
                LauncherNotification.repostIfMissing(application)
            }
            override fun addShortcut() = EntryIo.run { AppShortcut.add(application) }
            override fun removeShortcut() = EntryIo.run { AppShortcut.remove(application) }
            override fun startShake() = shake.start()
            override fun stopShake() = shake.stop()
            override fun showBubble(activity: Activity) = bubble.show(activity)
            override fun hideBubble(activity: Activity?) = bubble.hide(activity)
        },
        onBackground = onBackground,
    )

    fun start(initial: BugeyeConfig) {
        onMain {
            if (!registered) {
                registered = true
                application.registerActivityLifecycleCallbacks(this)
                controller.apply(initial)
                EarlyLifecycle.handOver(controller)
            } else {
                controller.apply(initial)
            }
        }
    }

    val hostActivity: Activity? get() = controller.front

    fun apply(updated: BugeyeConfig) = onMain { controller.apply(updated) }

    fun refreshNotification() = onMain { controller.refreshNotification() }

    private fun onShake() {
        val front = controller.front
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
    override fun onActivityResumed(activity: Activity) {
        controller.onResumed(activity)
        ExportLifecycle.onHostResumed(activity)
    }
    override fun onActivityPaused(activity: Activity) = controller.onPaused(activity)

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = ExportLifecycle.onHostDestroyed(activity)
}
