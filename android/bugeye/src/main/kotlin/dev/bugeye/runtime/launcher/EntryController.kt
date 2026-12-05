package dev.bugeye.runtime.launcher

import dev.bugeye.BugeyeConfig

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

/** No Android types, so it is testable on the JVM. Main thread only. */
internal class EntryController<A : Any>(
    private val actions: EntryActions<A>,
    private val onBackground: () -> Unit = {},
) {
    var config = BugeyeConfig.Builder().build()
        private set

    private var startedCount = 0

    // Oldest first. Split screen and desktop windows resume several activities, each gets a bubble.
    private val resumed = LinkedHashSet<A>()

    val front: A? get() = resumed.lastOrNull()

    fun apply(updated: BugeyeConfig) {
        val previous = config
        config = updated

        if (updated.showNotification) actions.postNotification() else actions.cancelNotification()
        if (updated.addAppShortcut) {
            actions.addShortcut()
        } else if (previous.addAppShortcut) {
            actions.removeShortcut()
        }
        if (updated.openOnShake && startedCount > 0) actions.startShake() else actions.stopShake()
        if (updated.showBubble) resumed.forEach(actions::showBubble) else actions.hideBubble(null)
    }

    fun refreshNotification() {
        if (config.showNotification) actions.postNotification()
    }

    fun onStarted() {
        startedCount++
        if (startedCount == 1) {
            if (config.openOnShake) actions.startShake()
            // Android 14 lets users dismiss ongoing notifications. Restore once per return to the foreground.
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
