package dev.bugeye.runtime.launcher

import android.app.Activity
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import dev.bugeye.runtime.theme.BugeyeTheme
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-xhdpi")
internal class BubbleTouchTest {

    private val failures = listOf(
        Failure("c3", 3, "500", "POST /cart", FailureTarget.Call(3)),
        Failure("k1", 2, null, "Crash: Boom", FailureTarget.Crash("k1")),
    )

    private var opened: FailureTarget? = null
    private var openCalls = 0
    private var hidden = false

    private val host = object : BubbleHost {
        override fun peekItems() = failures

        override fun open(target: FailureTarget?) {
            openCalls++
            opened = target
        }

        override fun hide() {
            hidden = true
        }
    }

    private lateinit var window: FrameLayout
    private lateinit var bubble: BubbleView
    private lateinit var activity: Activity

    @Before
    fun setUp() {
        BugeyeTheme.resolveAccent(null, null)
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        // Animations off, so every state change lands at once and the test checks the logic, not the frames.
        Settings.Global.putFloat(activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        window = FrameLayout(activity)
        activity.setContentView(window)
        bubble = BubbleView(activity, BubblePosition(onRight = true, yFraction = 0.4f), {}, host)
        window.addView(bubble, FrameLayout.LayoutParams(bubble.sizePx, bubble.sizePx))
        lay()
    }

    private fun lay() {
        window.measure(
            View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1560, View.MeasureSpec.EXACTLY),
        )
        window.layout(0, 0, 720, 1560)
    }

    private fun send(action: Int, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now, action, x, y, 0)
        bubble.dispatchTouchEvent(event)
        event.recycle()
    }

    private fun centre(): Pair<Float, Float> =
        (bubble.translationX + bubble.sizePx / 2f) to (bubble.translationY + bubble.sizePx / 2f)

    /** In frames, because an animation asks for the next frame only after the last one ran. */
    private fun idle(millis: Long) = repeat((millis / FRAME_MS + 1).toInt()) {
        shadowOf(activity.mainLooper).idleFor(FRAME_MS, TimeUnit.MILLISECONDS)
    }

    private fun peekCard(): PeekCard? =
        (0 until window.childCount).map(window::getChildAt).filterIsInstance<PeekCard>().firstOrNull()

    private fun cross(): HideTarget? =
        (0 until window.childCount).map(window::getChildAt).filterIsInstance<HideTarget>().firstOrNull()

    private companion object {
        const val FRAME_MS = 16L
    }

    private val longPress get() = ViewConfiguration.getLongPressTimeout().toLong() + 50

    @Test
    fun aTapOpensThePanelWithoutATarget() {
        var taps = 0
        bubble.setOnClickListener { taps++ }
        val (x, y) = centre()
        send(MotionEvent.ACTION_DOWN, x, y)
        send(MotionEvent.ACTION_UP, x, y)
        assertEquals(1, taps)
    }

    @Test
    fun holdingShowsThePeekAndSlidingOntoARowThenLiftingOpensIt() {
        val (x, y) = centre()
        send(MotionEvent.ACTION_DOWN, x, y)
        idle(longPress)
        val card = peekCard()!!
        lay()
        val at = IntArray(2)
        card.getChildAt(1).getLocationOnScreen(at)
        val rowX = at[0] + 20f
        val rowY = at[1] + 20f
        send(MotionEvent.ACTION_MOVE, rowX, rowY)
        send(MotionEvent.ACTION_UP, rowX, rowY)
        assertEquals(FailureTarget.Crash("k1"), opened)
        assertEquals(1, openCalls)
        assertNull(peekCard())
    }

    @Test
    fun liftingOutsideThePeekClosesItAndOpensNothing() {
        val (x, y) = centre()
        send(MotionEvent.ACTION_DOWN, x, y)
        idle(longPress)
        assertTrue(peekCard() != null)
        send(MotionEvent.ACTION_MOVE, 10f, 10f)
        send(MotionEvent.ACTION_UP, 10f, 10f)
        idle(500)
        assertEquals(0, openCalls)
        assertNull(peekCard())
        assertFalse(hidden)
    }

    @Test
    fun longPressNoLongerHidesTheBubble() {
        val (x, y) = centre()
        send(MotionEvent.ACTION_DOWN, x, y)
        idle(longPress)
        send(MotionEvent.ACTION_UP, x, y)
        idle(500)
        assertFalse(hidden)
    }

    @Test
    fun draggingShowsTheCrossAfterAMomentAndDroppingOnItHides() {
        val (x, y) = centre()
        send(MotionEvent.ACTION_DOWN, x, y)
        send(MotionEvent.ACTION_MOVE, x - 60, y + 60)
        assertNull(cross())
        idle(350)
        val target = cross()!!
        val goalX = target.translationX + target.sizePx / 2f
        val goalY = target.translationY + target.sizePx / 2f
        send(MotionEvent.ACTION_MOVE, goalX, goalY)
        idle(50)
        send(MotionEvent.ACTION_UP, goalX, goalY)
        assertTrue(hidden)
        assertNull(cross())
    }

    @Test
    fun droppingAnywhereElseKeepsTheBubbleAndRemovesTheCross() {
        val (x, y) = centre()
        send(MotionEvent.ACTION_DOWN, x, y)
        send(MotionEvent.ACTION_MOVE, x - 60, y - 60)
        idle(350)
        assertTrue(cross() != null)
        send(MotionEvent.ACTION_UP, x - 60, y - 60)
        idle(500)
        assertFalse(hidden)
        assertNull(cross())
    }
}
