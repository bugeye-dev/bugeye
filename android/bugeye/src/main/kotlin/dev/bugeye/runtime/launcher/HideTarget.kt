package dev.bugeye.runtime.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import dev.bugeye.runtime.theme.BugeyeMotion

/** The round cross a bubble is dragged onto to hide it until the app restarts. Dark in both themes. */
internal class HideTarget(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    val sizePx: Int = (SIZE_DP * density).toInt()
    private val disc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = DISC }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    private val cross = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2 * density
        strokeCap = Paint.Cap.ROUND
        color = Color.WHITE
    }

    /** True while the bubble is held by the target: it grows a little and its rim brightens. */
    var engaged: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            grow(if (value) ENGAGED_SCALE else 1f)
            invalidate()
        }

    init {
        alpha = 0f
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun grow(scale: Float) {
        if (BugeyeMotion.reduced(context)) {
            scaleX = scale
            scaleY = scale
            return
        }
        for (property in listOf(DynamicAnimation.SCALE_X, DynamicAnimation.SCALE_Y)) {
            SpringAnimation(this, property, scale).apply {
                spring.dampingRatio = BugeyeMotion.SPATIAL_DAMPING
                spring.stiffness = BugeyeMotion.SPATIAL_FAST_STIFFNESS
                start()
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        val r = width / 2f
        canvas.drawCircle(r, r, r, disc)
        rim.color = if (engaged) RIM_ENGAGED else RIM
        canvas.drawCircle(r, r, r - rim.strokeWidth / 2f, rim)
        val arm = 8 * density
        canvas.drawLine(r - arm, r - arm, r + arm, r + arm, cross)
        canvas.drawLine(r - arm, r + arm, r + arm, r - arm, cross)
    }

    companion object {
        const val SIZE_DP = 56

        /** The bubble is pulled in when its centre comes this close. */
        const val MAGNET_DP = 64

        private const val ENGAGED_SCALE = 1.12f
        private const val DISC = 0xEB121217.toInt()
        private const val RIM = 0x40FFFFFF
        private const val RIM_ENGAGED = 0xE6FFFFFF.toInt()
    }
}
