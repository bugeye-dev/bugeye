package dev.bugeye.runtime.network

import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture
import org.junit.Assert.assertEquals
import org.junit.Test

class TrafficLogTest {

    private fun exchange(id: Long, body: BodyCapture = BodyCapture.Pending) = HttpExchange(
        id = id, startedAtMillis = 0, method = "GET", url = "https://x.test/", host = "x.test", path = "/",
        requestHeaders = emptyList(), requestBody = BodyCapture.Absent, responseCode = 200,
        responseMessage = "OK", responseHeaders = emptyList(), responseBody = body,
        durationMillis = 1,
    )

    @Test
    fun updateReplacesTheMatchingEntryInPlace() {
        val log = TrafficLog()
        log.add(exchange(1))
        log.add(exchange(2))
        log.update(1) { it.copy(responseBody = BodyCapture.Binary(3)) }
        assertEquals(listOf(2L, 1L), log.exchanges.value.map { it.id })
        assertEquals(BodyCapture.Binary(3), log.findById(1)?.responseBody)
        assertEquals(BodyCapture.Pending, log.findById(2)?.responseBody)
    }

    @Test
    fun updatingAnEvictedEntryIsANoOp() {
        val log = TrafficLog(capacity = 1)
        log.add(exchange(1))
        log.add(exchange(2))
        log.update(1) { it.copy(responseBody = BodyCapture.Binary(3)) }
        assertEquals(listOf(2L), log.exchanges.value.map { it.id })
    }

    @Test
    fun byteBudgetEvictsTheOldestCalls() {
        val log = TrafficLog(byteBudget = 100)
        (1L..5L).forEach { log.add(exchange(it, BodyCapture.Captured("x".repeat(40), 40))) }
        // 40 chars each: only two fit in 100.
        assertEquals(listOf(5L, 4L), log.exchanges.value.map { it.id })
    }

    @Test
    fun truncatedBodiesCountAndAGrowingBodyEvictsOnUpdate() {
        val log = TrafficLog(byteBudget = 100)
        log.add(exchange(1, BodyCapture.Captured("x".repeat(40), 40)))
        log.add(exchange(2))
        log.update(2) { it.copy(responseBody = BodyCapture.Truncated("y".repeat(80), 5_000_000)) }
        assertEquals(listOf(2L), log.exchanges.value.map { it.id })
    }

    @Test
    fun theNewestCallIsKeptEvenWhenItAloneExceedsTheBudget() {
        val log = TrafficLog(byteBudget = 10)
        log.add(exchange(1, BodyCapture.Captured("x".repeat(40), 40)))
        assertEquals(listOf(1L), log.exchanges.value.map { it.id })
    }
}
