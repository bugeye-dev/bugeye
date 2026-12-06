package dev.bugeye.runtime.perf

import android.app.ApplicationExitInfo
import dev.bugeye.runtime.crashes.CrashKind
import dev.bugeye.runtime.crashes.CrashRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExitRecorderTest {

    private class Marker(var value: Long? = null) : ExitMarker {
        override fun read() = value
        override fun write(timestampMillis: Long) {
            value = timestampMillis
        }
    }

    private val recorded = mutableListOf<CrashRecord>()

    private fun exit(at: Long, reason: Int, trace: String? = null) = ExitInfo(
        timestampMillis = at,
        reason = reason,
        processName = "app",
        description = "d$at",
        status = 0,
        importance = 100,
        pssKb = 2048,
        rssKb = 0,
        anrTrace = { trace },
    )

    private fun recorder(marker: Marker, exits: List<ExitInfo>, now: Long = 9_000) =
        ExitRecorder({ exits }, marker, { recorded += it }, { now })

    @Test
    fun onlyRealProblemsAreRecordedOldestFirst() {
        val exits = listOf(
            exit(60, ApplicationExitInfo.REASON_LOW_MEMORY),
            exit(50, ApplicationExitInfo.REASON_USER_REQUESTED),
            exit(40, ApplicationExitInfo.REASON_USER_STOPPED),
            exit(35, ApplicationExitInfo.REASON_EXIT_SELF),
            exit(30, ApplicationExitInfo.REASON_SIGNALED),
            exit(25, ApplicationExitInfo.REASON_CRASH),
            exit(20, ApplicationExitInfo.REASON_CRASH_NATIVE),
            exit(15, ApplicationExitInfo.REASON_OTHER),
            exit(12, ApplicationExitInfo.REASON_UNKNOWN),
            exit(10, ApplicationExitInfo.REASON_ANR, trace = "main prio=5"),
            exit(8, ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE),
            exit(7, ApplicationExitInfo.REASON_INITIALIZATION_FAILURE),
        )
        recorder(Marker(5), exits).run()
        assertEquals(
            listOf("Initialization failure", "Excessive resource use", "ANR", "Native crash", "Low memory kill"),
            recorded.map { it.type },
        )
        assertTrue(recorded.all { it.kind == CrashKind.ABNORMAL_EXIT && it.isFatal })
        assertEquals(listOf(7L, 8L, 10L, 20L, 60L), recorded.map { it.timestampMillis })
    }

    @Test
    fun theRecordCarriesTheReasonDetailsAndAnrTrace() {
        recorder(Marker(0), listOf(exit(10, ApplicationExitInfo.REASON_ANR, "main prio=5"))).run()
        val record = recorded.single()
        assertEquals("d10", record.message)
        assertEquals("main prio=5", record.stackTrace)
        assertEquals("ANR", record.details["reason"])
        assertEquals("foreground", record.details["importance"])
        assertEquals("2048", record.details["pss-kb"])
        assertNull(record.details["rss-kb"])
    }

    @Test
    fun nothingIsRecordedTwice() {
        val marker = Marker(0)
        val exits = listOf(exit(10, ApplicationExitInfo.REASON_ANR))
        recorder(marker, exits).run()
        recorder(marker, exits).run()
        assertEquals(1, recorded.size)
        assertEquals(10L, marker.value)
    }

    @Test
    fun ignoredExitsStillMoveTheMarker() {
        val marker = Marker(0)
        recorder(marker, listOf(exit(10, ApplicationExitInfo.REASON_USER_REQUESTED))).run()
        assertTrue(recorded.isEmpty())
        assertEquals(10L, marker.value)
    }

    @Test
    fun theFirstRunRecordsNothingAndStartsFromTheNewestExit() {
        val marker = Marker(null)
        recorder(marker, listOf(exit(10, ApplicationExitInfo.REASON_ANR))).run()
        assertTrue(recorded.isEmpty())
        assertEquals(10L, marker.value)

        val fresh = Marker(null)
        recorder(fresh, emptyList(), now = 777).run()
        assertEquals(777L, fresh.value)
    }
}
