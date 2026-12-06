package dev.bugeye.runtime.launcher

import dev.bugeye.runtime.R

/** Where the bubble sat when it opened the panel, so the panel can close back into it. Main thread only. */
internal object BubbleOrigin {
    private var spot: BubblePosition? = null

    fun open(position: BubblePosition) {
        spot = position
    }

    /** Opened some other way: there is no origin to close into. */
    fun clear() {
        spot = null
    }

    /** The bubble is back; returns whether it should fade in after a close rather than just appear. */
    fun returned(): Boolean = (spot != null).also { spot = null }

    /** The closing animation that shrinks toward the bubble, or 0 when the bubble did not open the panel. */
    fun closeAnimation(): Int = spot?.let(::animationFor) ?: 0

    /** One animation per side and third of the height, since a pivot cannot be set at run time. */
    fun animationFor(position: BubblePosition): Int {
        val band = when {
            position.yFraction < 1f / 3 -> 0
            position.yFraction < 2f / 3 -> 1
            else -> 2
        }
        val right = intArrayOf(
            R.anim.bugeye_close_into_right_top,
            R.anim.bugeye_close_into_right_mid,
            R.anim.bugeye_close_into_right_bottom,
        )
        val left = intArrayOf(
            R.anim.bugeye_close_into_left_top,
            R.anim.bugeye_close_into_left_mid,
            R.anim.bugeye_close_into_left_bottom,
        )
        return (if (position.onRight) right else left)[band]
    }
}
