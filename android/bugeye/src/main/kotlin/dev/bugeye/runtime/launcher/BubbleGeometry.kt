package dev.bugeye.runtime.launcher

import kotlin.math.max
import kotlin.math.min

internal data class BubbleArea(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

/** Stored as a side and a height fraction, not pixels, so a rotation never strands the bubble. */
internal data class BubblePosition(val onRight: Boolean, val yFraction: Float) {
    companion object {
        val DEFAULT = BubblePosition(onRight = true, yFraction = 0.5f)
    }
}

internal object BubbleGeometry {

    fun place(position: BubblePosition, area: BubbleArea, size: Int, margin: Int): Pair<Int, Int> {
        val minX = area.left + margin
        val maxX = max(minX, area.right - margin - size)
        val x = if (position.onRight) maxX else minX
        val minY = area.top
        val maxY = max(minY, area.bottom - size)
        val y = minY + (position.yFraction.coerceIn(0f, 1f) * (maxY - minY)).toInt()
        return x to y
    }

    /** How far ahead a fling is read, so a flick toward a wall lands there even if released short of the middle. */
    const val LOOKAHEAD_SECONDS = 0.2f

    /** Picks the side from where the bubble would land ([vx], [vy] in px per second), not where it was let go. */
    fun snap(left: Float, top: Float, area: BubbleArea, size: Int, vx: Float = 0f, vy: Float = 0f): BubblePosition {
        val landingCentre = left + size / 2f + vx * LOOKAHEAD_SECONDS
        val onRight = landingCentre >= area.left + area.width / 2f
        val span = max(area.top, area.bottom - size) - area.top
        val landingTop = top + vy * LOOKAHEAD_SECONDS
        val fraction = if (span <= 0) 0.5f else ((landingTop - area.top) / span).coerceIn(0f, 1f)
        return BubblePosition(onRight, fraction)
    }

    fun clamp(left: Float, top: Float, area: BubbleArea, size: Int): Pair<Float, Float> {
        val maxX = max(area.left, area.right - size).toFloat()
        val maxY = max(area.top, area.bottom - size).toFloat()
        return min(max(left, area.left.toFloat()), maxX) to min(max(top, area.top.toFloat()), maxY)
    }
}
