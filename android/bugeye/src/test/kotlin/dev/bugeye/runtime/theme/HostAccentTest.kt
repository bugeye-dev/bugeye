package dev.bugeye.runtime.theme

import android.app.Activity
import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HostAccentTest {

    private val app: Application get() = RuntimeEnvironment.getApplication()

    private fun activity(theme: Int?): Activity =
        Robolectric.buildActivity(Activity::class.java).create().get().also { if (theme != null) it.setTheme(theme) }

    private fun styleId(name: String) = app.resources.getIdentifier(name, "style", app.packageName)

    @Test
    fun readsTheAppsColorPrimary() {
        val color = HostAccent.read(activity(styleId("HostThemed")), app)
        assertEquals(0xFF6200EE.toInt(), color)
    }

    @Test
    fun readsTheFrameworkAttrWhenTheAppSetsIt() {
        val color = HostAccent.read(activity(styleId("HostFrameworkAttr")), app)
        assertEquals(0xFF008577.toInt(), color)
    }

    @Test
    fun frameworkDefaultDoesNotCount() {
        assertNull(HostAccent.read(activity(android.R.style.Theme_Material_Light), app))
    }

    @Test
    fun unthemedActivityGivesNothing() {
        assertNull(HostAccent.read(activity(null), app))
    }

    @Test
    fun fallsBackToTheApplicationTheme() {
        app.setTheme(styleId("HostThemed"))
        assertEquals(0xFF6200EE.toInt(), HostAccent.read(null, app))
    }
}
