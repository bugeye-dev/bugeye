package dev.bugeye.runtime.crashes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import dev.bugeye.crashes.CrashEntry

class CrashTrimPolicyTest {

    private var nextId = 0L

    private fun entry(kind: CrashEntry.Kind) = CrashEntry(
        kind = kind, type = "T", message = null, stackTrace = null, threadName = null,
        outcome = CrashEntry.Outcome.NONE, id = nextId++,
    )

    @Test
    fun underTheCapNothingChanges() {
        val entries = List(5) { entry(CrashEntry.Kind.BREADCRUMB) }
        assertEquals(entries, CrashTrimPolicy.trim(entries, 10))
    }

    @Test
    fun breadcrumbsAreEvictedBeforeFatals() {
        val fatal = entry(CrashEntry.Kind.UNCAUGHT)
        val crumbs = List(10) { entry(CrashEntry.Kind.BREADCRUMB) }
        val entries = crumbs + fatal // the fatal is the oldest
        val trimmed = CrashTrimPolicy.trim(entries, 5)
        assertEquals(5, trimmed.size)
        assertTrue(fatal in trimmed)
        assertEquals(crumbs.take(4) + fatal, trimmed)
    }

    @Test
    fun handledErrorsAreEvictedBeforeFatals() {
        val fatal = entry(CrashEntry.Kind.UNCAUGHT)
        val handled = List(3) { entry(CrashEntry.Kind.HANDLED) }
        val trimmed = CrashTrimPolicy.trim(handled + fatal, 2)
        assertEquals(listOf(handled.first(), fatal), trimmed)
    }

    @Test
    fun theNewestFiftyFatalsSurviveAnyAmountOfNoise() {
        val fatals = List(60) { entry(CrashEntry.Kind.UNCAUGHT) }
        val noise = List(500) { entry(CrashEntry.Kind.BREADCRUMB) }
        val trimmed = CrashTrimPolicy.trim(noise + fatals, 100)
        assertEquals(100, trimmed.size)
        assertTrue(trimmed.containsAll(fatals))
    }

    @Test
    fun whenFatalsAloneExceedTheCapTheOldestGoFirst() {
        val fatals = List(300) { entry(CrashEntry.Kind.UNCAUGHT) }
        val trimmed = CrashTrimPolicy.trim(fatals, 200)
        assertEquals(fatals.take(200), trimmed)
    }

    @Test
    fun nonFatalsGoBeforeAnyFatalIsTouched() {
        val fatals = List(80) { entry(CrashEntry.Kind.UNCAUGHT) }
        val crumbs = List(10) { entry(CrashEntry.Kind.BREADCRUMB) }
        val trimmed = CrashTrimPolicy.trim(crumbs + fatals, 60)
        assertEquals(fatals.take(60), trimmed)
        assertTrue(trimmed.none { it.kind == CrashEntry.Kind.BREADCRUMB })
    }
}
