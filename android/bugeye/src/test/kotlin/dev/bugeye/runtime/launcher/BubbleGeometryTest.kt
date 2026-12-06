package dev.bugeye.runtime.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BubbleGeometryTest {

    private val area = BubbleArea(left = 0, top = 100, right = 1000, bottom = 1850)
    private val size = 100
    private val margin = 20

    @Test
    fun snapsToTheRightWhenDroppedInTheRightHalf() {
        assertTrue(BubbleGeometry.snap(600f, 500f, area, size).onRight)
    }

    @Test
    fun snapsToTheLeftWhenDroppedInTheLeftHalf() {
        assertFalse(BubbleGeometry.snap(100f, 500f, area, size).onRight)
    }

    @Test
    fun theMidpointSnapsRight() {
        assertTrue(BubbleGeometry.snap(450f, 500f, area, size).onRight)
    }

    @Test
    fun verticalFractionIsClampedToTheUsableArea() {
        assertEquals(0f, BubbleGeometry.snap(0f, -300f, area, size).yFraction, 0f)
        assertEquals(1f, BubbleGeometry.snap(0f, 5000f, area, size).yFraction, 0f)
    }

    @Test
    fun placementStaysInsideTheAreaForAnyFraction() {
        for (right in listOf(true, false)) {
            for (f in listOf(-1f, 0f, 0.3f, 1f, 4f)) {
                val (x, y) = BubbleGeometry.place(BubblePosition(right, f), area, size, margin)
                assertTrue(x >= area.left + margin && x + size <= area.right - margin + 0)
                assertTrue(y >= area.top && y + size <= area.bottom)
            }
        }
    }

    @Test
    fun placementSitsAgainstTheChosenEdge() {
        assertEquals(20, BubbleGeometry.place(BubblePosition(false, 0.5f), area, size, margin).first)
        assertEquals(880, BubbleGeometry.place(BubblePosition(true, 0.5f), area, size, margin).first)
    }

    @Test
    fun restoredPositionSurvivesRotation() {
        val portrait = BubblePosition(onRight = true, yFraction = 0.25f)
        val landscape = BubbleArea(left = 0, top = 60, right = 2000, bottom = 900)
        val (x, y) = BubbleGeometry.place(portrait, landscape, size, margin)
        assertEquals(1880, x)
        assertTrue(y in landscape.top..(landscape.bottom - size))
    }

    @Test
    fun cutoutInsetsMoveTheEdges() {
        val withCutout = BubbleArea(left = 80, top = 0, right = 1000, bottom = 500)
        assertEquals(100, BubbleGeometry.place(BubblePosition(false, 0f), withCutout, size, margin).first)
    }

    @Test
    fun anAreaSmallerThanTheBubbleDoesNotThrowOrGoNegative() {
        val tiny = BubbleArea(0, 0, 50, 50)
        val (x, y) = BubbleGeometry.place(BubblePosition.DEFAULT, tiny, size, margin)
        assertEquals(margin, x)
        assertEquals(0, y)
        assertEquals(0.5f, BubbleGeometry.snap(0f, 0f, tiny, size).yFraction, 0f)
    }

    @Test
    fun dragClampKeepsTheBubbleOnScreen() {
        assertEquals(0f to 100f, BubbleGeometry.clamp(-50f, 0f, area, size))
        assertEquals(900f to 1750f, BubbleGeometry.clamp(2000f, 4000f, area, size))
        assertEquals(300f to 400f, BubbleGeometry.clamp(300f, 400f, area, size))
    }

    @Test
    fun aFlickTowardTheLeftWallLandsLeftEvenWhenReleasedRightOfCentre() {
        assertTrue(BubbleGeometry.snap(600f, 500f, area, size).onRight)
        assertFalse(BubbleGeometry.snap(600f, 500f, area, size, vx = -3000f).onRight)
    }

    @Test
    fun aFlickTowardTheRightWallLandsRightEvenWhenReleasedLeftOfCentre() {
        assertFalse(BubbleGeometry.snap(300f, 500f, area, size).onRight)
        assertTrue(BubbleGeometry.snap(300f, 500f, area, size, vx = 3000f).onRight)
    }

    @Test
    fun aGentleDriftDoesNotChangeTheSide() {
        assertFalse(BubbleGeometry.snap(300f, 500f, area, size, vx = 200f).onRight)
    }

    @Test
    fun aVerticalFlingCarriesTheHeightAndIsClamped() {
        val still = BubbleGeometry.snap(0f, 500f, area, size).yFraction
        assertTrue(BubbleGeometry.snap(0f, 500f, area, size, vy = 1500f).yFraction > still)
        assertEquals(1f, BubbleGeometry.snap(0f, 500f, area, size, vy = 90000f).yFraction, 0f)
    }
}
