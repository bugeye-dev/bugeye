package dev.bugeye.runtime.launcher

import android.app.Activity
import android.os.Looper
import android.widget.FrameLayout
import dev.bugeye.runtime.theme.BugeyeTheme
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-xhdpi")
internal class BubbleReappearTest {

    private val host = object : BubbleHost {
        override fun peekItems() = emptyList<Failure>()

        override fun open(target: FailureTarget?) = Unit

        override fun hide() = Unit
    }

    private lateinit var window: FrameLayout
    private lateinit var bubble: BubbleView

    @Before
    fun setUp() {
        BugeyeTheme.resolveAccent(null, null)
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        window = FrameLayout(activity)
        activity.setContentView(window)
        bubble = BubbleView(activity, BubblePosition(onRight = true, yFraction = 0.4f), {}, host)
        window.addView(bubble, FrameLayout.LayoutParams(bubble.sizePx, bubble.sizePx))
    }

    @Test
    fun `comes back fully visible when it is laid out while fading in`() {
        bubble.reappear()
        window.layout(0, 0, 720, 1560)
        idle(500)

        assertEquals(1f, bubble.alpha)
    }

    private fun idle(millis: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))
}
