package dev.bugeye

import android.app.Activity
import dev.bugeye.startup.LaunchTimer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class LaunchTimerTest {

    private var waits = 0

    @Before
    fun hookWaiter() {
        LaunchTimer.resetForTest()
        LaunchTimer.firstFrameWaiter = { _, _ -> waits++ }
    }

    @After
    fun restore() = LaunchTimer.resetForTest()

    @Test
    fun theWindowIsNotTouchedUntilTheActivityResumes() {
        val callbacks = LaunchTimer.TrackerCallbacks(Activity::class.java)
        val activity = Activity()
        callbacks.onActivityCreated(activity, null)
        assertEquals(0, waits)
        callbacks.onActivityResumed(activity)
        assertEquals(1, waits)
        callbacks.onActivityResumed(activity)
        assertEquals(1, waits)
    }

    @Test
    fun aWaiterThatThrowsDoesNotReachTheHost() {
        LaunchTimer.firstFrameWaiter = { _, _ -> error("no window") }
        val callbacks = LaunchTimer.TrackerCallbacks(Activity::class.java)
        val activity = Activity()
        callbacks.onActivityCreated(activity, null)
        callbacks.onActivityResumed(activity)
    }
}
