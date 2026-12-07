package dev.bugeye.runtime.launcher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Looper
import android.view.View
import androidx.test.core.app.ApplicationProvider
import dev.bugeye.runtime.export.AppSnapshot
import dev.bugeye.runtime.export.ExportLifecycle
import dev.bugeye.runtime.export.ScreenshotAvailability
import dev.bugeye.runtime.theme.BugeyeTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-xhdpi")
internal class StartedToolsScreenshotTest {

    private val application: Application get() = ApplicationProvider.getApplicationContext()
    private lateinit var app: ActivityController<Activity>

    @Before
    fun setUp() {
        BugeyeTheme.resolveAccent(null, null)
        app = Robolectric.buildActivity(Activity::class.java).setup()
        app.get().setContentView(View(application).apply { setBackgroundColor(Color.RED) })
        shadowOf(Looper.getMainLooper()).idle()
        ExportLifecycle.onHostResumed(app.get())
        app.pause()
    }

    @After
    fun tearDown() {
        ExportLifecycle.onHostDestroyed(app.get())
        AppSnapshot.discard()
    }

    @Test
    fun `tools started by the notification picture the screen the user left`() {
        Robolectric.buildActivity(BugeyeHostActivity::class.java, Intent(application, BugeyeHostActivity::class.java))
            .create()

        assertEquals(ScreenshotAvailability.AVAILABLE, AppSnapshot.availability)
        val png = checkNotNull(AppSnapshot.png())
        val image = BitmapFactory.decodeByteArray(png, 0, png.size)
        assertEquals(Color.RED, image.getPixel(image.width / 2, image.height / 2))
    }

    @Test
    fun `tools opened from inside the app are not pictured again`() {
        val opened = Intent(application, BugeyeHostActivity::class.java)
            .putExtra(BugeyeHostActivity.EXTRA_CAPTURED, true)
        Robolectric.buildActivity(BugeyeHostActivity::class.java, opened).create()

        assertEquals(ScreenshotAvailability.NONE, AppSnapshot.availability)
    }
}
