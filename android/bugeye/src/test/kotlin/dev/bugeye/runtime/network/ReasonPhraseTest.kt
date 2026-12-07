package dev.bugeye.runtime.network

import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReasonPhraseTest {

    private fun exchange(code: Int?, message: String?) = HttpExchange(
        id = 1, startedAtMillis = 0, method = "GET", url = "https://x.test/", host = "x.test", path = "/",
        requestHeaders = emptyList(), requestBody = BodyCapture.Absent, responseCode = code,
        responseMessage = message, responseHeaders = emptyList(), responseBody = BodyCapture.Absent,
        durationMillis = 1, state = HttpExchange.State.COMPLETED,
    )

    @Test
    fun knownCodesUseTheRegistryPhrase() {
        val expected = mapOf(
            200 to "OK", 201 to "Created", 204 to "No Content", 301 to "Moved Permanently",
            404 to "Not Found", 418 to "I'm a Teapot", 429 to "Too Many Requests",
            500 to "Internal Server Error", 503 to "Service Unavailable",
        )
        expected.forEach { (code, phrase) -> assertEquals(phrase, ReasonPhrase.of(code)) }
    }

    @Test
    fun unknownCodesReadAsTheirClass() {
        assertEquals("Server error", ReasonPhrase.of(599))
        assertEquals("Client error", ReasonPhrase.of(499))
        assertEquals("Success", ReasonPhrase.of(299))
        assertEquals("Redirection", ReasonPhrase.of(399))
        assertEquals("Informational", ReasonPhrase.of(199))
    }

    @Test
    fun anHttp2ResponseWithNoMessageGetsTheStandardPhrase() {
        assertEquals("Not Found", exchange(404, "").reasonPhrase())
        assertEquals("OK", exchange(200, null).reasonPhrase())
    }

    @Test
    fun theServersOwnPhraseWinsWhenPresent() {
        assertEquals("Fine", exchange(200, "Fine").reasonPhrase())
        assertNull(exchange(null, "").reasonPhrase())
    }
}
