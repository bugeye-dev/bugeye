package dev.bugeye.runtime.screenshots

import android.app.Activity
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import androidx.compose.ui.graphics.toArgb
import com.dropbox.differ.SimpleImageComparator
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import dev.bugeye.runtime.launcher.BubbleHost
import dev.bugeye.runtime.launcher.BubblePosition
import dev.bugeye.runtime.launcher.BubbleView
import dev.bugeye.runtime.launcher.Failure
import dev.bugeye.runtime.launcher.FailureTarget
import dev.bugeye.runtime.launcher.HideTarget
import dev.bugeye.runtime.launcher.PeekCard
import dev.bugeye.runtime.theme.BugeyeTheme
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The bubble is a plain View, so its states are drawn into a stand-in for the host window. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-xhdpi")
internal class BubbleScreenshotTest {

    private lateinit var activity: Activity
    private lateinit var window: FrameLayout

    private val nothing = object : BubbleHost {
        override fun peekItems(): List<Failure> = emptyList()

        override fun open(target: FailureTarget?) = Unit

        override fun hide() = Unit
    }

    private val failures = listOf(
        Failure("c3", 4, "500", "POST /cart", FailureTarget.Call(3)),
        Failure("k1", 3, null, "Crash: IllegalStateException", FailureTarget.Crash("k1")),
        Failure("k2", 2, null, "Freeze", FailureTarget.Crash("k2"), freeze = true),
    )

    @Before
    fun setUp() {
        BugeyeTheme.resolveAccent(config = null, host = null)
        BugeyeTheme.setNight(false)
        val controller = Robolectric.buildActivity(Activity::class.java)
        controller.get().setTheme(android.R.style.Theme_Material_Light_NoActionBar)
        activity = controller.setup().get()
        window = FrameLayout(activity).apply { setBackgroundColor(BugeyeTheme.colors.canvas.toArgb()) }
        activity.setContentView(window, FrameLayout.LayoutParams(WIDTH, HEIGHT))
    }

    private fun bubble(position: BubblePosition = BubblePosition(onRight = true, yFraction = 0.4f)): BubbleView {
        val view = BubbleView(activity, position, {}, nothing)
        window.addView(view, FrameLayout.LayoutParams(view.sizePx, view.sizePx))
        return view
    }

    private fun settle() {
        window.measure(
            View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY),
        )
        window.layout(0, 0, WIDTH, HEIGHT)
    }

    private fun capture(name: String) {
        settle()
        window.captureRoboImage(
            "src/test/screenshots/$name.png",
            RoborazziOptions(
                compareOptions = RoborazziOptions.CompareOptions(
                    imageComparator = SimpleImageComparator(maxDistance = 0.007f),
                ),
            ),
        )
    }

    @Test
    fun bubbleAtRestUsesTheAccent() {
        bubble()
        capture("bubble-rest")
    }

    @Test
    fun bubbleWithAFailureBadge() {
        bubble().signal(3)
        capture("bubble-badge")
    }

    @Test
    fun peekOpenBesideTheBubble() = peek("bubble-peek")

    @Test
    fun peekFollowsTheDarkTheme() {
        BugeyeTheme.setNight(true)
        window.setBackgroundColor(BugeyeTheme.colors.canvas.toArgb())
        peek("bubble-peek_dark")
    }

    private fun peek(name: String) {
        val view = bubble()
        settle()
        val card = PeekCard(activity, failures)
        window.addView(card, FrameLayout.LayoutParams(card.widthPx, FrameLayout.LayoutParams.WRAP_CONTENT))
        card.translationX = view.translationX - card.widthPx - 8 * activity.resources.displayMetrics.density
        card.translationY = view.translationY + view.sizePx / 2f - card.heightPx / 2f
        settle()
        card.highlight(1)
        capture(name)
    }

    @Test
    fun crossShownWhileDragging() {
        val view = bubble(BubblePosition(onRight = true, yFraction = 0.8f))
        settle()
        val target = HideTarget(activity)
        window.addView(target, FrameLayout.LayoutParams(target.sizePx, target.sizePx))
        target.alpha = 1f
        target.translationX = (WIDTH - target.sizePx) / 2f
        target.translationY = HEIGHT - target.sizePx - 24 * activity.resources.displayMetrics.density - 100
        view.scaleX = 1.06f
        view.scaleY = 1.06f
        capture("bubble-hide-target")
    }

    @Test
    fun crossHoldingTheBubble() {
        val target = HideTarget(activity)
        window.addView(target, FrameLayout.LayoutParams(target.sizePx, target.sizePx))
        target.alpha = 1f
        target.engaged = true
        target.translationX = (WIDTH - target.sizePx) / 2f
        target.translationY = HEIGHT - target.sizePx - 100f
        // The held bubble sits on the cross and covers it.
        val view = bubble()
        settle()
        shadowOf(Looper.getMainLooper()).idle()
        view.translationX = target.translationX + (target.sizePx - view.sizePx) / 2f
        view.translationY = target.translationY + (target.sizePx - view.sizePx) / 2f
        capture("bubble-hide-target-engaged")
    }

    private companion object {
        const val WIDTH = 720
        const val HEIGHT = 1560
    }
}
