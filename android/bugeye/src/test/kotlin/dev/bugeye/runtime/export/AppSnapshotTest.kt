package dev.bugeye.runtime.export

import android.view.WindowManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSnapshotTest {

    @After
    fun tearDown() = AppSnapshot.discard()

    @Test
    fun aWindowWithTheSecureFlagIsSecure() {
        assertTrue(AppSnapshot.isSecure(WindowManager.LayoutParams.FLAG_SECURE))
        assertTrue(
            AppSnapshot.isSecure(
                WindowManager.LayoutParams.FLAG_SECURE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            ),
        )
        assertFalse(AppSnapshot.isSecure(0))
        assertFalse(AppSnapshot.isSecure(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON))
    }

    @Test
    fun aSecureScreenOffersNothingAndSaysWhy() {
        AppSnapshot.markBlocked()
        assertEquals(ScreenshotAvailability.BLOCKED_BY_SECURE_WINDOW, AppSnapshot.availability)
        assertFalse(AppSnapshot.isAvailable)
        assertNull(AppSnapshot.png())
    }

    @Test
    fun discardingAfterAnExportClearsTheAvailability() {
        AppSnapshot.markBlocked()
        AppSnapshot.discard()
        assertEquals(ScreenshotAvailability.NONE, AppSnapshot.availability)
        assertFalse(AppSnapshot.isAvailable)
    }
}
