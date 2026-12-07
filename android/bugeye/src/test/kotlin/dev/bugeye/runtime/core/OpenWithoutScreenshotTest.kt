package dev.bugeye.runtime.core

import android.app.Activity
import android.app.Application
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import dev.bugeye.runtime.crashes.CrashLog
import dev.bugeye.runtime.export.AppSnapshot
import dev.bugeye.runtime.export.ScreenshotAvailability
import dev.bugeye.runtime.flags.FlagBoard
import dev.bugeye.runtime.launcher.BubbleHost
import dev.bugeye.runtime.launcher.BubbleOrigin
import dev.bugeye.runtime.launcher.BubblePosition
import dev.bugeye.runtime.launcher.BubbleView
import dev.bugeye.runtime.launcher.BugeyeHostActivity
import dev.bugeye.runtime.launcher.Failure
import dev.bugeye.runtime.launcher.FailureTarget
import dev.bugeye.runtime.mocking.MockBook
import dev.bugeye.runtime.persist.BugeyeStorage
import dev.bugeye.runtime.theme.BugeyeTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-xhdpi")
internal class OpenWithoutScreenshotTest {

    private val application: Application get() = ApplicationProvider.getApplicationContext()
    private val hub by lazy {
        BugeyeHub(application, RuntimeState(FlagBoard(application), MockBook(application), CrashLog(application)))
    }

    @After
    fun tearDown() {
        AppSnapshot.discard()
        BubbleOrigin.clear()
        hub.launchStats.flush()
        hub.webTrail.flush()
        BugeyeStorage.flush()
    }

    @Test
    fun `the bubble opens the tools without a screenshot when the capture throws`() {
        val (activity, bubble) = screenWithBubble(Unpaintable(application))

        hub.openFromBubble(activity, bubble, BubblePosition.DEFAULT)

        val started = shadowOf(activity).nextStartedActivity
        assertEquals(BugeyeHostActivity::class.java.name, started.component?.className)
        assertEquals(ScreenshotAvailability.NONE, AppSnapshot.availability)
        assertEquals(View.VISIBLE, bubble.visibility)
    }

    @Test
    fun `the screenshot leaves the bubble out`() {
        val content = View(application).apply { setBackgroundColor(Color.RED) }
        val (activity, bubble) = screenWithBubble(content)

        AppSnapshot.capture(activity)

        val png = checkNotNull(AppSnapshot.png())
        val image = BitmapFactory.decodeByteArray(png, 0, png.size)
        val center = IntArray(2).also(bubble::getLocationInWindow)
        assertEquals(Color.RED, image.getPixel(center[0] + bubble.width / 2, center[1] + bubble.height / 2))
        assertEquals(View.VISIBLE, bubble.visibility)
    }

    private fun screenWithBubble(content: View): Pair<Activity, BubbleView> {
        BugeyeTheme.resolveAccent(null, null)
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.setContentView(content)
        val bubble = BubbleView(activity, BubblePosition.DEFAULT, {}, NoHost)
        (activity.window.decorView as ViewGroup).addView(
            bubble,
            FrameLayout.LayoutParams(bubble.sizePx, bubble.sizePx),
        )
        shadowOf(Looper.getMainLooper()).idle()
        return activity to bubble
    }

    /** Fails the way a software canvas does when it meets a hardware bitmap. */
    private class Unpaintable(context: Context) : View(context) {
        override fun onDraw(canvas: Canvas) =
            throw IllegalArgumentException("Software rendering doesn't support hardware bitmaps")
    }

    private object NoHost : BubbleHost {
        override fun peekItems() = emptyList<Failure>()

        override fun open(target: FailureTarget?) = Unit

        override fun hide() = Unit
    }
}
