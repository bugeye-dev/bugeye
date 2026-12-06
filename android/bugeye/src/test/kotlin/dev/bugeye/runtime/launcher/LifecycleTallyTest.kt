package dev.bugeye.runtime.launcher

import dev.bugeye.BugeyeConfig
import org.junit.Assert.assertEquals
import org.junit.Test

class LifecycleTallyTest {

    private class Shown : EntryActions<String> {
        val bubbles = mutableListOf<String>()
        var shakes = 0
        override fun postNotification() = Unit
        override fun cancelNotification() = Unit
        override fun repostNotificationIfMissing() = Unit
        override fun addShortcut() = Unit
        override fun removeShortcut() = Unit
        override fun startShake() {
            shakes++
        }
        override fun stopShake() = Unit
        override fun showBubble(activity: String) {
            bubbles += activity
        }
        override fun hideBubble(activity: String?) = Unit
    }

    @Test
    fun anActivityResumedBeforeStartStillGetsItsBubble() {
        val tally = LifecycleTally<String>()
        tally.onStarted()
        tally.onResumed("main")

        val actions = Shown()
        val controller = EntryController(actions)
        controller.apply(BugeyeConfig.Builder().showBubble(true).openOnShake(true).build())
        tally.replayInto(controller)

        assertEquals(listOf("main"), actions.bubbles)
        assertEquals(1, actions.shakes)
        assertEquals("main", controller.front)
    }

    @Test
    fun anActivityPausedBeforeStartIsNotReplayed() {
        val tally = LifecycleTally<String>()
        tally.onStarted()
        tally.onResumed("a")
        tally.onPaused("a")

        val actions = Shown()
        val controller = EntryController(actions)
        controller.apply(BugeyeConfig.Builder().showBubble(true).build())
        tally.replayInto(controller)

        assertEquals(emptyList<String>(), actions.bubbles)
    }
}
