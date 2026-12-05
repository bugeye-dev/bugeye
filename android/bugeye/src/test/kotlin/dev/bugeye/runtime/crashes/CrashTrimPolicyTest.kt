package dev.bugeye.runtime.crashes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashTrimPolicyTest {

    private fun entry(kind: CrashKind) = CrashRecord(kind, "T", null, null, null)

    @Test
    fun underTheCapNothingChanges() {
        val entries = List(5) { entry(CrashKind.BREADCRUMB) }
        assertEquals(entries, CrashTrimPolicy.trim(entries, 10))
    }

    @Test
    fun breadcrumbsAreEvictedBeforeFatals() {
        val fatal = entry(CrashKind.UNCAUGHT)
        val crumbs = List(10) { entry(CrashKind.BREADCRUMB) }
        val entries = crumbs + fatal // the fatal is the oldest
        val trimmed = CrashTrimPolicy.trim(entries, 5)
        assertEquals(5, trimmed.size)
        assertTrue(fatal in trimmed)
    }

    @Test
    fun theNewestFiftyFatalsSurviveAnyAmountOfNoise() {
        val fatals = List(60) { entry(CrashKind.UNCAUGHT) }
        val noise = List(500) { entry(CrashKind.BREADCRUMB) }
        val trimmed = CrashTrimPolicy.trim(noise + fatals, 100)
        assertEquals(100, trimmed.size)
        assertEquals(fatals.take(50), trimmed.filter { it.isFatal })
    }

    @Test
    fun whenFatalsAloneExceedTheCapTheOldestGoFirst() {
        val fatals = List(300) { entry(CrashKind.UNCAUGHT) }
        val trimmed = CrashTrimPolicy.trim(fatals, 200)
        assertEquals(fatals.take(200), trimmed)
    }

    @Test
    fun fatalsOlderThanTheNewestFiftyAgeOutWithEverythingElse() {
        val fatals = List(80) { entry(CrashKind.UNCAUGHT) }
        val crumbs = List(10) { entry(CrashKind.BREADCRUMB) }
        val trimmed = CrashTrimPolicy.trim(crumbs + fatals, 60)
        assertEquals(crumbs + fatals.take(50), trimmed)
    }

    @Test
    fun aFullCrashHistoryStillRecordsNewBreadcrumbs() {
        val crumb = entry(CrashKind.BREADCRUMB)
        val fatals = List(200) { entry(CrashKind.UNCAUGHT) }
        val trimmed = CrashTrimPolicy.trim(listOf(crumb) + fatals, 200)
        assertEquals(crumb, trimmed.first())
        assertEquals(fatals.take(199), trimmed.drop(1))
    }

    @Test
    fun crashAndAbnormalExitCountAsFatalLikeUncaught() {
        val fatals = List(30) { entry(CrashKind.CRASH) } + List(30) { entry(CrashKind.ABNORMAL_EXIT) }
        val noise = List(100) { entry(CrashKind.HANG) } + List(100) { entry(CrashKind.DIAGNOSTIC) }
        val trimmed = CrashTrimPolicy.trim(noise + fatals, 60)
        assertEquals(fatals.take(50), trimmed.filter { it.isFatal })
    }
}
