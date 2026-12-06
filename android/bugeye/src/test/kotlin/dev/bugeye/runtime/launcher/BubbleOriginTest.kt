package dev.bugeye.runtime.launcher

import dev.bugeye.runtime.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal class BubbleOriginTest {

    @After
    fun reset() = BubbleOrigin.clear()

    @Test
    fun closesTowardTheSideAndThirdTheBubbleSat() {
        assertEquals(
            R.anim.bugeye_close_into_right_top,
            BubbleOrigin.animationFor(BubblePosition(onRight = true, yFraction = 0.1f)),
        )
        assertEquals(
            R.anim.bugeye_close_into_left_mid,
            BubbleOrigin.animationFor(BubblePosition(onRight = false, yFraction = 0.5f)),
        )
        assertEquals(
            R.anim.bugeye_close_into_right_bottom,
            BubbleOrigin.animationFor(BubblePosition(onRight = true, yFraction = 0.9f)),
        )
    }

    @Test
    fun noOriginMeansNoCloseAnimation() {
        assertEquals(0, BubbleOrigin.closeAnimation())
    }

    @Test
    fun theBubbleFadesBackInOnlyAfterItOpenedThePanel() {
        assertFalse(BubbleOrigin.returned())
        BubbleOrigin.open(BubblePosition.DEFAULT)
        assertTrue(BubbleOrigin.closeAnimation() != 0)
        assertTrue(BubbleOrigin.returned())
        assertFalse(BubbleOrigin.returned())
    }
}
