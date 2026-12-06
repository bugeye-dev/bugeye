package dev.bugeye.runtime.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import dev.bugeye.runtime.theme.BugeyeTheme

/** The card the bubble shows on a long press: the last failures, one line each. */
@SuppressLint("ViewConstructor")
internal class PeekCard(context: Context, private val failures: List<Failure>) : LinearLayout(context) {

    private val density = resources.displayMetrics.density
    private val palette = BugeyeTheme.colors
    private val rows = ArrayList<TextView>()
    private var lit = -1

    val widthPx: Int = (WIDTH_DP * density).toInt()

    init {
        orientation = VERTICAL
        elevation = 8 * density
        background = GradientDrawable().apply {
            setColor(palette.surface.toArgb())
            cornerRadius = 16 * density
            setStroke(density.toInt().coerceAtLeast(1), palette.border.toArgb())
        }
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, 16 * density)
            }
        }
        clipToOutline = true
        if (failures.isEmpty()) {
            addRow("No failures yet", muted = true)
        } else {
            failures.forEach { addRow(it.label, muted = false) }
        }
    }

    private fun addRow(text: String, muted: Boolean) {
        val row = TextView(context).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.MONOSPACE
            setTextColor((if (muted) palette.textSecondary else palette.textPrimary).toArgb())
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            setPadding((16 * density).toInt(), 0, (16 * density).toInt(), 0)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        rows += row
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, (ROW_DP * density).toInt()))
    }

    /** The failure under the finger, or -1 when it is over the empty note or outside the card. */
    fun rowAt(rawX: Float, rawY: Float): Int {
        if (failures.isEmpty()) return -1
        val at = IntArray(2)
        rows.forEachIndexed { i, row ->
            row.getLocationOnScreen(at)
            if (rawX >= at[0] && rawX < at[0] + row.width && rawY >= at[1] && rawY < at[1] + row.height) return i
        }
        return -1
    }

    fun failureAt(index: Int): Failure? = failures.getOrNull(index)

    /** Marks one row as the one a lift would open. */
    fun highlight(index: Int) {
        if (index == lit) return
        lit = index
        rows.forEachIndexed { i, row ->
            row.setBackgroundColor(if (i == index) palette.accentSubtle.toArgb() else Color.TRANSPARENT)
        }
    }

    val heightPx: Int get() = ((ROW_DP * rows.size) * density).toInt()

    private companion object {
        const val WIDTH_DP = 248
        const val ROW_DP = 48
    }
}
