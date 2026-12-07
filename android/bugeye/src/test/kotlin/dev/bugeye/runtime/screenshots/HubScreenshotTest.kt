package dev.bugeye.runtime.screenshots

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.core.graphics.PathParser
import dev.bugeye.BugeyeAppearance
import dev.bugeye.runtime.core.AppIdentity
import dev.bugeye.runtime.core.HOME_TOP_BAR_TAG
import dev.bugeye.runtime.core.HubScreen
import dev.bugeye.runtime.core.TOGGLE_TAG
import dev.bugeye.runtime.theme.BugeyeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

internal class HubScreenshotTest : ScreenshotTest() {

    private fun identity(icon: () -> Drawable? = ::sampleIcon) = AppIdentity(
        name = "Fernway",
        version = "3.8.1 (412)",
        buildType = "Debug",
        packageName = "com.example.fernway",
        device = "Pixel 8",
        system = "Android 15",
        loadIcon = icon,
    ).also { it.icon(ICON_PX) }

    @Test
    fun hub() {
        show(title = null) { HubScreen(identity()) }
        capture("hub")
    }

    @Test
    fun hubWithFailures() {
        ScreenshotData.traffic().forEach(hub.traffic::add)
        ScreenshotData.crashes().forEach { hub.crashLog.record(it) }
        ScreenshotData.rules().forEach(hub.mockBook::upsert)
        show(title = null) { HubScreen(identity()) }
        capture("hub-failures")
    }

    @Test
    fun hubDark() {
        useDark()
        show(title = null) { HubScreen(identity()) }
        capture("hub")
    }

    @Test
    fun homeTopBar() {
        show(title = null) { HubScreen(identity()) }
        rule.onNodeWithTag(TOGGLE_TAG).assertContentDescriptionEquals("Switch to dark appearance")
        captureNode(HOME_TOP_BAR_TAG, "home-top-bar")
    }

    @Test
    fun homeTopBarDark() {
        useDark()
        show(title = null) { HubScreen(identity()) }
        rule.onNodeWithTag(TOGGLE_TAG).assertContentDescriptionEquals("Switch to light appearance")
        captureNode(HOME_TOP_BAR_TAG, "home-top-bar")
    }

    @Test
    fun tappingTheToggleSwitchesAndSaves() {
        show(title = null) { HubScreen(identity()) }
        rule.onNodeWithTag(TOGGLE_TAG).performClick()
        rule.waitForIdle()
        assertTrue(BugeyeTheme.colors.night)
        assertEquals(BugeyeAppearance.Dark, BugeyeTheme.chosen)
        rule.onNodeWithTag(TOGGLE_TAG).assertContentDescriptionEquals("Switch to light appearance")
        BugeyeTheme.choose(BugeyeAppearance.Auto)
    }

    @Test
    fun hubWithoutAnIcon() {
        show(title = null) { HubScreen(identity { null }) }
        capture("hub-no-icon")
    }

    @Test
    fun hubAtTheLargestFont() {
        val long = AppIdentity(
            name = "Fernway Field Notes for Teams",
            version = "3.8.1 (412)",
            buildType = "Debug",
            packageName = "com.example.fernway.fieldnotes.teams.debug",
            device = "Pixel 8",
            system = "Android 15",
            loadIcon = ::sampleIcon,
        ).also { it.icon(ICON_PX) }
        show(title = null, fontScale = 2f) { HubScreen(long) }
        capture("hub", fontScale = 2f)
    }

    private companion object {
        // 60 dp at xhdpi.
        const val ICON_PX = 120

        /** The sample app's adaptive icon, rebuilt here since its resources are not on this classpath. */
        fun sampleIcon(): Drawable = AdaptiveIconDrawable(ColorDrawable(0xFF3355FF.toInt()), VectorPath(SAMPLE_GLYPH))

        const val SAMPLE_GLYPH = "M54,38a16,16 0,1 1,0 32a16,16 0,1 1,0 -32z M73,32a5,5 0,1 1,0 10a5,5 0,1 1,0 -10z"
    }

    /** A white path in a 108 by 108 viewport, like the sample's foreground vector. */
    private class VectorPath(data: String) : Drawable() {
        private val source: Path = PathParser.createPathFromPathData(data)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }

        override fun draw(canvas: Canvas) {
            val scaled = Path(source)
            scaled.transform(
                Matrix().apply {
                    setScale(bounds.width() / 108f, bounds.height() / 108f)
                    postTranslate(bounds.left.toFloat(), bounds.top.toFloat())
                },
            )
            canvas.drawPath(scaled, paint)
        }

        override fun setAlpha(alpha: Int) = Unit

        override fun setColorFilter(colorFilter: ColorFilter?) = Unit

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
