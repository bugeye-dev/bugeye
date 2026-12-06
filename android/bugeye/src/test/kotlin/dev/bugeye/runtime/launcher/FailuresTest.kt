package dev.bugeye.runtime.launcher

import dev.bugeye.mocking.MockAction
import dev.bugeye.network.HttpExchange
import dev.bugeye.runtime.crashes.CrashKind
import dev.bugeye.runtime.crashes.CrashRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal class FailuresTest {

    private fun call(id: Long, code: Int?, at: Long, error: String? = null, mock: HttpExchange.MockRecord? = null) =
        HttpExchange(
            id = id, startedAtMillis = at, method = "POST", url = "https://x/cart", host = "x", path = "/cart",
            requestHeaders = emptyList(), requestBody = HttpExchange.BodyCapture.Absent, responseCode = code,
            responseMessage = null, responseHeaders = emptyList(), responseBody = HttpExchange.BodyCapture.Absent,
            durationMillis = 5, error = error, mock = mock,
        )

    private fun crash(id: String, kind: CrashKind, at: Long, type: String = "java.lang.IllegalStateException") =
        CrashRecord(kind, type, "boom", null, null, id = id, timestampMillis = at)

    @Test
    fun fiveHundredsAndThrownCallsAreFailuresButFourHundredsAreNot() {
        assertTrue(Failures.isFailure(call(1, 500, 0)))
        assertTrue(Failures.isFailure(call(2, null, 0, error = "timeout")))
        assertFalse(Failures.isFailure(call(3, 404, 0)))
        assertFalse(Failures.isFailure(call(4, 200, 0)))
    }

    @Test
    fun aMockedFailureIsNotAFailure() {
        val mocked = call(1, 500, 0, mock = HttpExchange.MockRecord("rule", "r", MockAction.RESPOND, 0))
        assertFalse(Failures.isFailure(mocked))
    }

    @Test
    fun crashesAndFreezesCountButBreadcrumbsDoNot() {
        assertTrue(Failures.isFailure(crash("a", CrashKind.UNCAUGHT, 0)))
        assertTrue(Failures.isFailure(crash("b", CrashKind.HANG, 0)))
        assertTrue(Failures.isFailure(crash("c", CrashKind.HANDLED_ERROR, 0)))
        assertFalse(Failures.isFailure(crash("d", CrashKind.BREADCRUMB, 0)))
        assertFalse(Failures.isFailure(crash("e", CrashKind.DIAGNOSTIC, 0)))
    }

    @Test
    fun peekIsTheLastThreeNewestFirstAcrossCallsAndCrashes() {
        val calls =
            listOf(call(1, 500, 10), call(2, 200, 20), call(3, 503, 30), call(4, 404, 40), call(5, null, 50, "x"))
        val crashes = listOf(crash("k1", CrashKind.UNCAUGHT, 45), crash("k2", CrashKind.BREADCRUMB, 60))
        val labels = Failures.latest(calls, crashes).map { it.label }
        assertEquals(listOf("ERR POST /cart", "Crash: IllegalStateException", "503 POST /cart"), labels)
    }

    @Test
    fun peekWithNothingWrongIsEmpty() {
        assertTrue(Failures.latest(listOf(call(1, 200, 0)), emptyList()).isEmpty())
    }

    @Test
    fun peekTargetsMatchTheirKind() {
        val latest = Failures.latest(listOf(call(7, 500, 5)), listOf(crash("k", CrashKind.HANG, 9)))
        assertEquals(FailureTarget.Crash("k"), latest[0].target)
        assertEquals(FailureTarget.Call(7), latest[1].target)
    }

    @Test
    fun theCounterCountsEachNewFailureOnce() {
        val counter = FailureCounter(sinceMillis = 100)
        val first = Failures.all(listOf(call(1, 500, 150)), emptyList())
        assertTrue(counter.update(first))
        assertEquals(1, counter.count)
        assertFalse(counter.update(first))
        assertEquals(1, counter.count)
        assertTrue(counter.update(Failures.all(listOf(call(2, 502, 160), call(1, 500, 150)), emptyList())))
        assertEquals(2, counter.count)
    }

    @Test
    fun failuresFromBeforeTheProcessStartedDoNotCount() {
        val counter = FailureCounter(sinceMillis = 100)
        assertFalse(counter.update(Failures.all(emptyList(), listOf(crash("old", CrashKind.CRASH, 50)))))
        assertEquals(0, counter.count)
    }

    @Test
    fun acknowledgingClearsTheCountAndIsNotRecountedLater() {
        val counter = FailureCounter(sinceMillis = 0)
        val failures = Failures.all(listOf(call(1, 500, 5)), emptyList())
        counter.update(failures)
        counter.acknowledge(failures)
        assertEquals(0, counter.count)
        assertFalse(counter.update(failures))
    }
}
