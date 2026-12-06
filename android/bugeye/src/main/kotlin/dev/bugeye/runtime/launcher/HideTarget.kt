package dev.bugeye.runtime.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import androidx.compose.ui.graphics.toArgb
import dev.bugeye.runtime.theme.BugeyeTheme

/** The round cross a bubble is dragged onto to hide it until the app restarts. */
internal class HideTarget(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    val sizePx: Int = (SIZE_DP * density).toInt()
    private val palette = BugeyeTheme.colors
    private val disc = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cross = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2 * density
        strokeCap = Paint.Cap.ROUND
    }

    /** True while the bubble is held by the target: the disc turns to the error colour. */
    var engaged: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    init {
        alpha = 0f
        elevation = 6 * density
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        val r = width / 2f
        disc.color = (if (engaged) palette.danger else palette.surface).toArgb()
        canvas.drawCircle(r, r, r, disc)
        cross.color = (if (engaged) palette.onAccent else palette.textPrimary).toArgb()
        val arm = 8 * density
        canvas.drawLine(r - arm, r - arm, r + arm, r + arm, cross)
        canvas.drawLine(r - arm, r + arm, r + arm, r - arm, cross)
    }

    companion object {
        const val SIZE_DP = 56

        /** The bubble is pulled in when its centre comes this close. */
        const val MAGNET_DP = 64
    }
}
