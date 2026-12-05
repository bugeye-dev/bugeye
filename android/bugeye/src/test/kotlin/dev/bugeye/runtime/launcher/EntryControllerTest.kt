package dev.bugeye.runtime.launcher

import dev.bugeye.BugeyeConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EntryControllerTest {

    private class Recorder : EntryActions<String> {
        val log = mutableListOf<String>()
        override fun postNotification() { log += "notify" }
        override fun cancelNotification() { log += "cancel" }
        override fun repostNotificationIfMissing() { log += "repost" }
        override fun addShortcut() { log += "shortcut+" }
        override fun removeShortcut() { log += "shortcut-" }
        override fun startShake() { log += "shake+" }
        override fun stopShake() { log += "shake-" }
        override fun showBubble(activity: String) { log += "bubble+$activity" }
        override fun hideBubble(activity: String?) { log += "bubble-${activity ?: "*"}" }
    }

    private fun config(
        notification: Boolean = false,
        shortcut: Boolean = false,
        shake: Boolean = false,
        bubble: Boolean = false,
    ) = BugeyeConfig.Builder()
        .showNotification(notification)
        .addAppShortcut(shortcut)
        .openOnShake(shake)
        .showBubble(bubble)
        .build()

    private val actions = Recorder()
    private val controller = EntryController(actions)

    @Test
    fun eachFlagTurnsItsEntryPointOnAndOff() {
        controller.apply(config(notification = true, shortcut = true, bubble = true))
        assertEquals(listOf("notify", "shortcut+", "shake-"), actions.log)

        actions.log.clear()
        controller.apply(config())
        // The shortcut is removed because this run had added it; the notification is cancelled.
        assertEquals(listOf("cancel", "shortcut-", "shake-", "bubble-*"), actions.log)
    }

    @Test
    fun aFirstConfigWithoutTheShortcutRemovesALeftoverOne() {
        controller.apply(config())
        assertEquals(listOf("cancel", "shortcut-", "shake-", "bubble-*"), actions.log)

        // Once it is off, applying again does not touch the shortcuts.
        actions.log.clear()
        controller.apply(config())
        assertEquals(listOf("cancel", "shake-", "bubble-*"), actions.log)
    }

    @Test
    fun shakeFollowsTheForeground() {
        controller.apply(config(shake = true))
        assertEquals(listOf("cancel", "shortcut-", "shake-", "bubble-*"), actions.log)

        actions.log.clear()
        controller.onStarted()
        controller.onStarted()
        assertEquals(listOf("shake+"), actions.log)

        actions.log.clear()
        controller.onStopped()
        assertEquals(emptyList<String>(), actions.log)
        controller.onStopped()
        assertEquals(listOf("shake-"), actions.log)
    }

    @Test
    fun theNotificationIsRepostedOnlyWhenTheAppReturnsToTheForeground() {
        controller.apply(config(notification = true))
        actions.log.clear()

        controller.onStarted()
        controller.onStarted()
        assertEquals(listOf("repost"), actions.log)

        actions.log.clear()
        controller.onStopped()
        controller.onStopped()
        controller.onStarted()
        assertEquals(listOf("shake-", "repost"), actions.log)
    }

    @Test
    fun noRepostWhenTheNotificationIsOff() {
        controller.apply(config())
        actions.log.clear()
        controller.onStarted()
        assertEquals(emptyList<String>(), actions.log)
    }

    @Test
    fun theBubbleFollowsEveryResumedActivityAndLeavesWhenItPauses() {
        controller.apply(config(bubble = true))
        actions.log.clear()

        controller.onResumed("a")
        controller.onResumed("b")
        assertEquals(listOf("bubble+a", "bubble+b"), actions.log)
        assertEquals("b", controller.front)

        // Pausing one window leaves the other one's bubble alone and makes it the front.
        actions.log.clear()
        controller.onPaused("b")
        assertEquals(listOf("bubble-b"), actions.log)
        assertEquals("a", controller.front)

        controller.onPaused("a")
        assertNull(controller.front)
    }

    @Test
    fun switchingTheBubbleOnShowsItOnEveryResumedActivity() {
        controller.apply(config())
        controller.onResumed("a")
        controller.onResumed("b")
        actions.log.clear()

        controller.apply(config(bubble = true))
        assertEquals(listOf("cancel", "shake-", "bubble+a", "bubble+b"), actions.log)
    }

    @Test
    fun noBubbleOnResumeWhenItIsOff() {
        controller.apply(config())
        actions.log.clear()
        controller.onResumed("a")
        assertEquals(emptyList<String>(), actions.log)
    }

    @Test
    fun goingToTheBackgroundRunsTheCallbackOnce() {
        var backgrounded = 0
        val controller = EntryController(Recorder(), onBackground = { backgrounded++ })
        controller.onStarted()
        controller.onStarted()
        controller.onStopped()
        assertEquals(0, backgrounded)
        controller.onStopped()
        assertEquals(1, backgrounded)
    }

    @Test
    fun refreshingTheNotificationHonoursTheFlag() {
        controller.apply(config())
        actions.log.clear()
        controller.refreshNotification()
        assertEquals(emptyList<String>(), actions.log)

        controller.apply(config(notification = true))
        actions.log.clear()
        controller.refreshNotification()
        assertEquals(listOf("notify"), actions.log)
    }
}
