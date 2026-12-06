package dev.bugeye.runtime.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal class LiveListTest {

    @Test
    fun nothingIsNewAtTheTop() {
        val tracker = NewRowsTracker(listOf(1, 2))
        assertEquals(0, tracker.count(listOf(3, 2, 1), atTop = true))
    }

    @Test
    fun rowsArrivingBelowTheTopAreCounted() {
        val tracker = NewRowsTracker(listOf(1, 2))
        assertEquals(0, tracker.count(listOf(2, 1), atTop = false))
        assertEquals(1, tracker.count(listOf(3, 2, 1), atTop = false))
        assertEquals(3, tracker.count(listOf(5, 4, 3, 2, 1), atTop = false))
    }

    @Test
    fun scrollingBackToTheTopClearsTheCount() {
        val tracker = NewRowsTracker(listOf(1))
        assertEquals(2, tracker.count(listOf(3, 2, 1), atTop = false))
        assertEquals(0, tracker.count(listOf(3, 2, 1), atTop = true))
        assertEquals(1, tracker.count(listOf(4, 3, 2, 1), atTop = false))
    }

    @Test
    fun aRowThatLeftTheListDoesNotCount() {
        val tracker = NewRowsTracker(listOf(1, 2, 3))
        assertEquals(0, tracker.count(listOf(3, 2), atTop = false))
    }

    @Test
    fun onlyRowsAfterTheFirstShowingAnimateIn() {
        val arrivals = Arrivals(listOf(1, 2))
        assertFalse(arrivals.isNew(1))
        assertTrue(arrivals.isNew(3))
        arrivals.markSeen(listOf(3))
        assertFalse(arrivals.isNew(3))
    }
}
