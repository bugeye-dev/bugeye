package dev.bugeye.runtime.network

import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture
import org.junit.Assert.assertEquals
import org.junit.Test

class StatusLabelTest {

    private fun exchange(code: Int?, state: HttpExchange.State) = HttpExchange(
        id = 1, startedAtMillis = 0, method = "GET", url = "https://x.test/", host = "x.test", path = "/",
        requestHeaders = emptyList(), requestBody = BodyCapture.Absent, responseCode = code,
        responseMessage = null, responseHeaders = emptyList(), responseBody = BodyCapture.Absent,
        durationMillis = 1, state = state,
    )

    @Test
    fun labelIsTheStatusCodeOrAMarkerForTheState() {
        assertEquals("404", exchange(404, HttpExchange.State.COMPLETED).statusLabel())
        assertEquals("…", exchange(null, HttpExchange.State.IN_FLIGHT).statusLabel())
        assertEquals("ERR", exchange(null, HttpExchange.State.FAILED).statusLabel())
        assertEquals("—", exchange(null, HttpExchange.State.COMPLETED).statusLabel())
    }
}
