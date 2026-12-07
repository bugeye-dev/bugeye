package dev.bugeye.runtime.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.StrictMode
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.PathParser
import androidx.core.graphics.withTranslation
import dev.bugeye.runtime.R
import dev.bugeye.runtime.theme.BugeyeColors
import dev.bugeye.runtime.theme.BugeyeRadius
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.Symbol

/** The card the bubble shows on a long press: the last failures, each with its status tile, in Bugeye's own look. */
@SuppressLint("ViewConstructor")
internal class PeekCard(context: Context, private val failures: List<Failure>) : LinearLayout(context) {

    private val density = resources.displayMetrics.density
    private val palette = BugeyeTheme.colors
    private val font = onest(context)
    private val rows = ArrayList<View>()
    private val lines = ArrayList<TextView>()
    private var lit = -1

    val widthPx: Int = dp(WIDTH_DP)

    init {
        orientation = VERTICAL
        val inset = dp(INSET_DP)
        setPadding(inset, inset, inset, inset)
        background = GradientDrawable().apply {
            setColor(palette.surface.toArgb())
            cornerRadius = BugeyeRadius.md.value * density
            // The card depth: a hairline in dark, a soft shadow in light.
            if (palette.night) setStroke(density.toInt().coerceAtLeast(1), palette.border.toArgb())
        }
        if (!palette.night) {
            elevation = SHADOW_DP * density
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                outlineAmbientShadowColor = palette.shadowInk.toArgb()
                outlineSpotShadowColor = palette.shadowInk.toArgb()
            }
        }
        if (failures.isEmpty()) {
            addView(
                line("No failures yet", WEIGHT_NORMAL, palette.textSecondary).apply {
                    setPadding(dp(12), 0, dp(12), 0)
                },
                LayoutParams(LayoutParams.MATCH_PARENT, dp(ROW_DP)),
            )
        } else {
            failures.forEach(::addRow)
        }
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    private fun addRow(failure: Failure) {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(12), 0)
        }
        row.addView(StatusMark(context, failure, palette, font), LayoutParams(dp(TILE_DP), dp(TILE_DP)))
        val text = line(failure.line, WEIGHT_SEMIBOLD, palette.textPrimary)
        row.addView(text, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(10) })
        rows += row
        lines += text
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, dp(ROW_DP)))
    }

    private fun line(text: String, weight: Int, color: Color) = TextView(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        useOnest(this, weight)
        setTextColor(color.toArgb())
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL
        includeFontPadding = false
    }

    private fun useOnest(view: TextView, weight: Int) {
        if (font != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            view.typeface = font
            view.fontVariationSettings = "'wght' $weight"
        } else {
            view.setTypeface(Typeface.DEFAULT, if (weight >= WEIGHT_SEMIBOLD) Typeface.BOLD else Typeface.NORMAL)
        }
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

    /** Marks one row as the one a lift would open, in the accent tint of a selected pill. */
    fun highlight(index: Int) {
        if (index == lit) return
        lit = index
        val radius = (BugeyeRadius.md.value - INSET_DP) * density
        rows.forEachIndexed { i, row ->
            row.background = if (i == index) {
                GradientDrawable().apply {
                    setColor(palette.accentSubtle.toArgb())
                    cornerRadius = radius
                }
            } else {
                null
            }
            lines[i].setTextColor((if (i == index) palette.accentText else palette.textPrimary).toArgb())
        }
    }

    val heightPx: Int get() = dp(ROW_DP * maxOf(1, rows.size) + INSET_DP * 2)

    private fun dp(value: Int) = (value * density).toInt()

    /** A row's status tile in the error tone: the call's code, or a glyph. */
    private class StatusMark(context: Context, private val failure: Failure, palette: BugeyeColors, font: Typeface?) :
        View(context) {
        private val density = resources.displayMetrics.density
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.dangerSubtle.toArgb() }
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.dangerText.toArgb()
            textAlign = Paint.Align.CENTER
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
            fontFeatureSettings = "tnum"
            if (font != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                typeface = font
                fontVariationSettings = "'wght' $WEIGHT_SEMIBOLD"
            } else {
                typeface = Typeface.DEFAULT_BOLD
            }
        }
        private val glyph = if (failure.code == null) {
            PathParser.createPathFromPathData((if (failure.freeze) Symbol.Warning else Symbol.Error).path)
        } else {
            null
        }
        private val box = RectF()

        override fun onDraw(canvas: Canvas) {
            box.set(0f, 0f, width.toFloat(), height.toFloat())
            val radius = BugeyeRadius.sm.value * density
            canvas.drawRoundRect(box, radius, radius, fill)
            val code = failure.code
            if (code != null) {
                canvas.drawText(code, width / 2f, height / 2f - (ink.descent() + ink.ascent()) / 2f, ink)
                return
            }
            val path = glyph ?: return
            // Material Symbols draw on a 960 grid whose y runs from -960 to 0.
            val size = GLYPH_DP * density
            canvas.withTranslation((width - size) / 2f, (height - size) / 2f) {
                scale(size / GRID, size / GRID)
                translate(0f, GRID)
                drawPath(path, ink)
            }
        }
    }

    private companion object {
        const val WIDTH_DP = 248
        const val ROW_DP = 48
        const val INSET_DP = 6
        const val TILE_DP = 32
        const val GLYPH_DP = 18
        const val SHADOW_DP = 8
        const val GRID = 960f
        const val WEIGHT_NORMAL = 400
        const val WEIGHT_SEMIBOLD = 600

        /** Null below API 26, where the variable font cannot vary; the system font stands in. */
        fun onest(context: Context): Typeface? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val policy = StrictMode.allowThreadDiskReads()
            try {
                runCatching { ResourcesCompat.getFont(context, R.font.bugeye_onest) }.getOrNull()
            } finally {
                StrictMode.setThreadPolicy(policy)
            }
        } else {
            null
        }
    }
}
