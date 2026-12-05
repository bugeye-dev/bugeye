package dev.bugeye.runtime.launcher

import android.content.pm.ApplicationInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseGuardTest {

    private val debuggable = ApplicationInfo.FLAG_DEBUGGABLE
    private val otherFlags = ApplicationInfo.FLAG_HAS_CODE

    @Test
    fun aDebuggableAppIsAllowed() {
        assertTrue(ReleaseGuard.isAllowed(debuggable, allowInRelease = null))
        assertTrue(ReleaseGuard.isAllowed(debuggable or otherFlags, allowInRelease = false))
    }

    @Test
    fun aReleaseAppIsRefusedByDefault() {
        assertFalse(ReleaseGuard.isAllowed(otherFlags, allowInRelease = null))
        assertFalse(ReleaseGuard.isAllowed(0, allowInRelease = false))
    }

    @Test
    fun theMetaDataLetsAReleaseAppIn() {
        assertTrue(ReleaseGuard.isAllowed(otherFlags, allowInRelease = true))
    }
}
