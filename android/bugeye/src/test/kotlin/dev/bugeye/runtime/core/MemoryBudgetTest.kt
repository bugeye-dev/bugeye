package dev.bugeye.runtime.core

import org.junit.Assert.assertEquals
import org.junit.Test

class MemoryBudgetTest {

    private val max = 32L * 1024 * 1024

    @Test
    fun aQuarterOfTheBudgetPerHundredTwentyEightMegabytes() {
        assertEquals(max / 4, MemoryBudget.scaled(max, 128))
        assertEquals(max / 2, MemoryBudget.scaled(max, 256))
    }

    @Test
    fun bigHeapsAreCappedAndTinyOnesKeepAFloor() {
        assertEquals(max, MemoryBudget.scaled(max, 512))
        assertEquals(max, MemoryBudget.scaled(max, 1024))
        assertEquals(max / 8, MemoryBudget.scaled(max, 32))
    }
}
