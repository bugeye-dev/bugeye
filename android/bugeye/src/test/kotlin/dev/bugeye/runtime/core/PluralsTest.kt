package dev.bugeye.runtime.core

import org.junit.Assert.assertEquals
import org.junit.Test

class PluralsTest {

    @Test
    fun oneIsSingular() = assertEquals("1 page load", counted(1, "page load"))

    @Test
    fun zeroAndManyArePlural() {
        assertEquals("0 calls", counted(0, "call"))
        assertEquals("12 calls", counted(12, "call"))
    }

    @Test
    fun irregularPluralIsUsed() {
        assertEquals("1 address", counted(1, "address", "addresses"))
        assertEquals("3 addresses", counted(3, "address", "addresses"))
    }
}
