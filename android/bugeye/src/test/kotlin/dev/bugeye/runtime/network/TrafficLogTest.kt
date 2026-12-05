package dev.bugeye.runtime.network

import dev.bugeye.network.HttpExchange.BodyCapture
import org.junit.Assert.assertEquals
import org.junit.Test
import dev.bugeye.network.HttpExchange

class TrafficLogTest {

    private fun exchange(id: Long) = HttpExchange(
        id = id, startedAtMillis = 0, method = "GET", url = "https://x.test/", host = "x.test", path = "/",
        requestHeaders = emptyMap(), requestBody = BodyCapture.Absent, responseCode = 200,
        responseMessage = "OK", responseHeaders = emptyMap(), responseBody = BodyCapture.Pending,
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
}
