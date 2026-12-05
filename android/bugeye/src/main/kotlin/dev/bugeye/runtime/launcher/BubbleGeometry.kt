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

    fun snap(left: Float, top: Float, area: BubbleArea, size: Int): BubblePosition {
        val onRight = left + size / 2f >= area.left + area.width / 2f
        val span = max(area.top, area.bottom - size) - area.top
        val fraction = if (span <= 0) 0.5f else ((top - area.top) / span).coerceIn(0f, 1f)
        return BubblePosition(onRight, fraction)
    }

    fun clamp(left: Float, top: Float, area: BubbleArea, size: Int): Pair<Float, Float> {
        val maxX = max(area.left, area.right - size).toFloat()
        val maxY = max(area.top, area.bottom - size).toFloat()
        return min(max(left, area.left.toFloat()), maxX) to min(max(top, area.top.toFloat()), maxY)
    }
}
