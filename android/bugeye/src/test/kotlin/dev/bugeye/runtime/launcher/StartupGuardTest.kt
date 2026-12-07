package dev.bugeye.runtime.launcher

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StartupGuardTest {

    private val context: Context = RuntimeEnvironment.getApplication()

    @Test
    fun aThrowingStartDoesNotReachTheCaller() {
        StartupGuard.run("start") { throw IllegalStateException("locked") }
        var ran = false
        StartupGuard.run("start") { ran = true }
        assertTrue(ran)
    }

    @Test
    fun startWaitsForTheUnlockAndThenRunsOnce() {
        var starts = 0
        var unlock: () -> Unit = {}
        StartupGuard.whenUnlocked(context, unlocked = { false }, listen = { unlock = it }) { starts++ }
        assertEquals(0, starts)
        unlock()
        assertEquals(1, starts)
    }

    @Test
    fun anUnlockedUserStartsAtOnceAndAFailingStartIsContained() {
        var starts = 0
        StartupGuard.whenUnlocked(context, unlocked = { true }) { starts++ }
        StartupGuard.whenUnlocked(context, unlocked = { true }) { error("boom") }
        assertEquals(1, starts)
    }
}
