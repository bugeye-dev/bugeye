package dev.bugeye.runtime.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class ShortcutPolicyTest {

    private val own = ShortcutPolicy.SHORTCUT_ID

    @Test
    fun pushesWhenThereIsFreeRoom() {
        assertEquals(ShortcutDecision.PUSH, ShortcutPolicy.decide(listOf("a", "b"), maxCount = 4))
    }

    @Test
    fun pushesWhenTheAppHasNone() {
        assertEquals(ShortcutDecision.PUSH, ShortcutPolicy.decide(emptyList(), maxCount = 4))
    }

    @Test
    fun skipsWhenTheAppAlreadyUsesEverySlot() {
        assertEquals(ShortcutDecision.SKIP, ShortcutPolicy.decide(listOf("a", "b", "c", "d"), maxCount = 4))
    }

    @Test
    fun updatesInPlaceEvenWhenFullIfItAlreadyOwnsASlot() {
        assertEquals(ShortcutDecision.PUSH, ShortcutPolicy.decide(listOf("a", "b", "c", own), maxCount = 4))
    }

    @Test
    fun skipsWhenTheLimitIsUnknown() {
        assertEquals(ShortcutDecision.SKIP, ShortcutPolicy.decide(emptyList(), maxCount = 0))
    }

    @Test
    fun manifestShortcutsTakeUpSlotsToo() {
        // Two static plus three dynamic fills a limit of five: pushing would evict one of the app's own.
        assertEquals(ShortcutDecision.SKIP, ShortcutPolicy.decide(listOf("a", "b", "c"), maxCount = 5, staticCount = 2))
        assertEquals(ShortcutDecision.PUSH, ShortcutPolicy.decide(listOf("a", "b"), maxCount = 5, staticCount = 2))
    }

    @Test
    fun anExistingOwnSlotStillUpdatesWhenStaticOnesFillTheRest() {
        assertEquals(ShortcutDecision.PUSH, ShortcutPolicy.decide(listOf("a", own), maxCount = 4, staticCount = 2))
    }
}
