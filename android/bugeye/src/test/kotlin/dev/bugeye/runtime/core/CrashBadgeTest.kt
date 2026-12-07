package dev.bugeye.runtime.core

import dev.bugeye.runtime.crashes.CrashKind
import dev.bugeye.runtime.crashes.CrashRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CrashBadgeTest {

    private fun record(kind: CrashKind, details: Map<String, String> = emptyMap()) =
        CrashRecord(kind, "Type", null, null, null, details)

    @Test
    fun breadcrumbsAloneShowNoBadge() = assertNull(crashBadge(List(10) { record(CrashKind.BREADCRUMB) }))

    @Test
    fun countsFailuresOnly() {
        val records = listOf(
            record(CrashKind.UNCAUGHT),
            record(CrashKind.HANG),
            record(CrashKind.BREADCRUMB),
            record(CrashKind.DIAGNOSTIC),
            record(CrashKind.HANDLED_ERROR, mapOf(CrashRecord.OUTCOME_KEY to CrashRecord.SUPPRESSED)),
        )
        assertEquals("2 crashes", crashBadge(records))
    }
}
