package dev.bugeye.runtime.launcher

import dev.bugeye.BugeyeConfig

/** What the entry points can do. [A] stands for the host's activity type. */
internal interface EntryActions<A : Any> {
    fun postNotification()
    fun cancelNotification()
    fun repostNotificationIfMissing()
    fun addShortcut()
    fun removeShortcut()
    fun startShake()
    fun stopShake()
    fun showBubble(activity: A)
    fun hideBubble(activity: A?)
}

/**
 * Decides which entry points are on, from the configuration and the foreground state. No Android
 * types: [EntryActions] does the work, so this is testable on the JVM. Main thread only.
 */
internal class EntryController<A : Any>(
    private val actions: EntryActions<A>,
    private val onBackground: () -> Unit = {},
) {
    var config = BugeyeConfig.Builder().build()
        private set

    private var startedCount = 0

    // Every resumed activity, oldest first. With multi-resume (split screen, desktop windows) more
    // than one is resumed at once, and each of them gets the bubble.
    private val resumed = LinkedHashSet<A>()

    /** The most recently resumed activity, if any. */
    val front: A? get() = resumed.lastOrNull()

    /** Adds or removes each entry point to match [updated]. */
    fun apply(updated: BugeyeConfig) {
        val previous = config
        config = updated

        if (updated.showNotification) actions.postNotification() else actions.cancelNotification()
        if (updated.addAppShortcut) actions.addShortcut() else if (previous.addAppShortcut) actions.removeShortcut()
        if (updated.openOnShake && startedCount > 0) actions.startShake() else actions.stopShake()
        if (updated.showBubble) resumed.forEach(actions::showBubble) else actions.hideBubble(null)
    }

    /** Puts the notification up if it is wanted, e.g. right after the user grants the permission. */
    fun refreshNotification() {
        if (config.showNotification) actions.postNotification()
    }

    fun onStarted() {
        startedCount++
        if (startedCount == 1) {
            if (config.openOnShake) actions.startShake()
            // Android 14 lets users dismiss ongoing notifications; restore it once per return to the
            // foreground, never while the app is busy, so a dismissal sticks until the next return.
            if (config.showNotification) actions.repostNotificationIfMissing()
        }
    }

    fun onStopped() {
        startedCount = (startedCount - 1).coerceAtLeast(0)
        if (startedCount == 0) {
            actions.stopShake()
            onBackground()
        }
    }

    fun onResumed(activity: A) {
        resumed.remove(activity)
        resumed.add(activity)
        if (config.showBubble) actions.showBubble(activity)
    }

    fun onPaused(activity: A) {
        resumed.remove(activity)
        actions.hideBubble(activity)
    }
}
