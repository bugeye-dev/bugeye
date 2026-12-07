package dev.bugeye.runtime.launcher

import android.app.Activity
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import dev.bugeye.runtime.theme.BugeyeTheme
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Animations on: removing the cross lays the window out while the bubble shrinks away. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-xhdpi")
internal class BubbleDropTest {

    private var hidden = false

    private val host = object : BubbleHost {
        override fun peekItems() = emptyList<Failure>()

        override fun open(target: FailureTarget?) = Unit

        override fun hide() {
            hidden = true
        }
    }

    private lateinit var activity: Activity
    private lateinit var window: FrameLayout
    private lateinit var bubble: BubbleView

    @Before
    fun setUp() {
        BugeyeTheme.resolveAccent(null, null)
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        window = FrameLayout(activity)
        activity.setContentView(window)
        bubble = BubbleView(activity, BubblePosition(onRight = true, yFraction = 0.4f), {}, host)
        window.addView(bubble, FrameLayout.LayoutParams(bubble.sizePx, bubble.sizePx))
        window.measure(
            View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1560, View.MeasureSpec.EXACTLY),
        )
        window.layout(0, 0, 720, 1560)
        idle(100)
    }

    @Test
    fun droppingOnTheCrossHidesTheBubble() {
        val (x, y) = centre()
        send(MotionEvent.ACTION_DOWN, x, y)
        send(MotionEvent.ACTION_MOVE, x - 60, y + 60)
        idle(350)
        val target = (0 until window.childCount).map(window::getChildAt).filterIsInstance<HideTarget>().single()
        val goalX = target.translationX + target.sizePx / 2f
        val goalY = target.translationY + target.sizePx / 2f
        send(MotionEvent.ACTION_MOVE, goalX, goalY)
        idle(400)
        send(MotionEvent.ACTION_UP, goalX, goalY)
        idle(400)

        assertTrue(hidden)
    }

    private fun centre(): Pair<Float, Float> =
        (bubble.translationX + bubble.sizePx / 2f) to (bubble.translationY + bubble.sizePx / 2f)

    private fun send(action: Int, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now, action, x, y, 0)
        bubble.dispatchTouchEvent(event)
        event.recycle()
    }

    private fun idle(millis: Long) = repeat((millis / FRAME_MS + 1).toInt()) {
        shadowOf(activity.mainLooper).idleFor(FRAME_MS, TimeUnit.MILLISECONDS)
    }

    private companion object {
        const val FRAME_MS = 16L
    }
}
