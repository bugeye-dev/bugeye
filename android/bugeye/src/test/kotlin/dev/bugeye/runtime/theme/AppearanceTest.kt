package dev.bugeye.runtime.theme

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.bugeye.BugeyeAppearance
import dev.bugeye.BugeyeAppearance.Auto
import dev.bugeye.BugeyeAppearance.Dark
import dev.bugeye.BugeyeAppearance.Light
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppearanceTest {

    @Test
    fun theSavedChoiceBeatsTheConfigAndTheHost() {
        assertTrue(Appearance.night(chosen = Dark, configured = Light, hostNight = false))
        assertFalse(Appearance.night(chosen = Light, configured = Dark, hostNight = true))
    }

    @Test
    fun theConfigBeatsTheHostWhenNothingIsSaved() {
        assertFalse(Appearance.night(chosen = Auto, configured = Light, hostNight = true))
        assertTrue(Appearance.night(chosen = Auto, configured = Dark, hostNight = false))
    }

    @Test
    fun autoFollowsTheHost() {
        assertTrue(Appearance.night(chosen = Auto, configured = Auto, hostNight = true))
        assertFalse(Appearance.night(chosen = Auto, configured = Auto, hostNight = false))
    }

    @Test
    fun theChoiceIsSavedInBugeyesOwnPreferences() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("dev.bugeye.ui", Context.MODE_PRIVATE)
        val store = AppearanceStore(prefs)
        assertEquals(Auto, store.chosen)
        store.chosen = Dark
        assertEquals(Dark, AppearanceStore(prefs).chosen)
        assertEquals("dark", prefs.getString("appearance", null))
        store.chosen = Auto
        assertFalse(prefs.contains("appearance"))
        assertEquals(Auto, AppearanceStore(prefs).chosen)
    }

    @Test
    fun choosingRebuildsTheColours() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        BugeyeTheme.choose(Auto)
        BugeyeTheme.resolveNight(context, configured = Light)
        assertFalse(BugeyeTheme.colors.night)
        BugeyeTheme.choose(Dark)
        assertTrue(BugeyeTheme.colors.night)
        assertEquals(Dark, BugeyeTheme.chosen)
        BugeyeTheme.choose(BugeyeAppearance.Auto)
        assertFalse(BugeyeTheme.colors.night)
    }
}
