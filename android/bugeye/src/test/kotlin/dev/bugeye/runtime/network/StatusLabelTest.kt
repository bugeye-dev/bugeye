package dev.bugeye.runtime.network

import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture
import dev.bugeye.runtime.theme.StatusKind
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
        assertEquals("", exchange(null, HttpExchange.State.IN_FLIGHT).statusLabel())
        assertEquals("", exchange(200, HttpExchange.State.IN_FLIGHT).statusLabel())
        assertEquals("ERR", exchange(null, HttpExchange.State.FAILED).statusLabel())
        assertEquals("—", exchange(null, HttpExchange.State.COMPLETED).statusLabel())
    }

    @Test
    fun anInFlightTileIsNeutralUntilTheCallLands() {
        assertEquals(StatusKind.Neutral, exchange(500, HttpExchange.State.IN_FLIGHT).tileKind())
        assertEquals(StatusKind.Failed, exchange(500, HttpExchange.State.COMPLETED).tileKind())
    }

    @Test
    fun toneFollowsTheStatusClass() {
        fun tone(code: Int?, state: HttpExchange.State = HttpExchange.State.COMPLETED) =
            exchange(code, state).statusTone()
        assertEquals(StatusTone.SUCCESS, tone(204))
        assertEquals(StatusTone.NEUTRAL, tone(302))
        assertEquals(StatusTone.WARNING, tone(404))
        assertEquals(StatusTone.ERROR, tone(503))
        assertEquals(StatusTone.ERROR, tone(null, HttpExchange.State.FAILED))
        assertEquals(StatusTone.NEUTRAL, tone(null, HttpExchange.State.IN_FLIGHT))
    }

    @Test
    fun aHopIsLabelledByWhatMadeTheClientFollowUp() {
        fun hop(code: Int?) = exchange(code, HttpExchange.State.COMPLETED).copy(redirectHop = true)
        assertEquals("Redirect 302", hop(302).hopLabel())
        assertEquals("Auth retry 401", hop(401).hopLabel())
        assertEquals("Proxy auth 407", hop(407).hopLabel())
        assertEquals("Retry 503", hop(503).hopLabel())
        assertEquals(null, exchange(302, HttpExchange.State.COMPLETED).hopLabel())
    }
}
