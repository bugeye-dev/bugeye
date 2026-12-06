package dev.bugeye.runtime.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

internal class RouteDepthTest {

    @Test
    fun homeIsShallowestAndDetailsAreDeepest() {
        assertEquals(0, routeDepth("home"))
        assertEquals(1, routeDepth("network"))
        assertEquals(2, routeDepth("network_detail"))
        assertEquals(2, routeDepth("crash_detail"))
    }

    @Test
    fun openingADetailGoesForwardAndLeavingItGoesBack() {
        assertTrue(routeDepth("network_detail") > routeDepth("network"))
        assertTrue(routeDepth("home") < routeDepth("network"))
    }

    @Test
    fun backGoesToWhereTheScreenWasOpenedFrom() {
        assertEquals("network", parentOf("network_detail", "mocks", "activity"))
        assertEquals("mocks", parentOf("mock_edit", "mocks", "activity"))
        assertEquals("network_detail", parentOf("mock_edit", "network_detail", "activity"))
        assertEquals("performance", parentOf("crash_detail", "mocks", "performance"))
        assertEquals("home", parentOf("network", "mocks", "activity"))
    }
}
