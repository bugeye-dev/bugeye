package dev.bugeye.runtime.theme

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal class DisclosureTest {

    @Test
    fun smallGroupsUnfoldWithMotion() {
        assertTrue(unfoldsAnimated(children = 50, reduced = false))
    }

    @Test
    fun pastFiftyChildrenItOpensInstantly() {
        assertFalse(unfoldsAnimated(children = 51, reduced = false))
    }

    @Test
    fun reducedMotionAlwaysOpensInstantly() {
        assertFalse(unfoldsAnimated(children = 3, reduced = true))
    }
}
