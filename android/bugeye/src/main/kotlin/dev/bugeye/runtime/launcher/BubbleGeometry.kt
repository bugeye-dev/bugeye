package dev.bugeye.runtime.launcher

import kotlin.math.max
import kotlin.math.min

/** The area a bubble may occupy, in pixels: the window minus system bars and cutouts. */
internal data class BubbleArea(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

/**
 * Where the bubble rests: against the left or right edge, at a fraction of the usable height.
 * Stored this way, not as pixels, so a rotation or a different screen never strands it.
 */
internal data class BubblePosition(val onRight: Boolean, val yFraction: Float) {
    companion object {
        val DEFAULT = BubblePosition(onRight = true, yFraction = 0.5f)
    }
}

/** Pure layout maths for the floating bubble. */
internal object BubbleGeometry {

    /** Top-left pixel of the bubble for [position] inside [area]. Always fully inside the area. */
    fun place(position: BubblePosition, area: BubbleArea, size: Int, margin: Int): Pair<Int, Int> {
        val minX = area.left + margin
        val maxX = max(minX, area.right - margin - size)
        val x = if (position.onRight) maxX else minX
        val minY = area.top
        val maxY = max(minY, area.bottom - size)
        val y = minY + (position.yFraction.coerceIn(0f, 1f) * (maxY - minY)).toInt()
        return x to y
    }

    /** Snaps a dragged bubble, given its top-left, to the nearest side edge and clamps it vertically. */
    fun snap(left: Float, top: Float, area: BubbleArea, size: Int): BubblePosition {
        val onRight = left + size / 2f >= area.left + area.width / 2f
        val span = max(area.top, area.bottom - size) - area.top
        val fraction = if (span <= 0) 0.5f else ((top - area.top) / span).coerceIn(0f, 1f)
        return BubblePosition(onRight, fraction)
    }

    /** Clamps a free drag position so the bubble never leaves [area] while moving. */
    fun clamp(left: Float, top: Float, area: BubbleArea, size: Int): Pair<Float, Float> {
        val maxX = max(area.left, area.right - size).toFloat()
        val maxY = max(area.top, area.bottom - size).toFloat()
        return min(max(left, area.left.toFloat()), maxX) to min(max(top, area.top.toFloat()), maxY)
    }
}
