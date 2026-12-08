package dev.bugeye.runtime.tools

import dev.bugeye.tools.InfoValue
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class InfoTextTest {

    @Test
    fun nullShowsADash() {
        assertEquals("—", InfoText.shown(null, secret = false))
        assertEquals("—", InfoText.shown(null, secret = true))
    }

    @Test
    fun aPlainValueShowsAsIs() {
        assertEquals("u_48213", InfoText.shown("u_48213", secret = false))
    }

    @Test
    fun aSecretShowsTheMaskAndItsLastFourOnceItHasEightCharacters() {
        assertEquals("••••", InfoText.shown("", secret = true))
        assertEquals("••••", InfoText.shown("1234567", secret = true))
        assertEquals("••••5678", InfoText.shown("12345678", secret = true))
        assertEquals("••••9f3a", InfoText.shown("fcm:APA91bG-9f3a", secret = true))
    }

    @Test
    fun theLastFourCountCharactersNotCodeUnits() {
        assertEquals("••••", InfoText.masked("🔑🔑🔑🔑🔑🔑🔑"))
        assertEquals("••••🔑🔑🔑🔑", InfoText.masked("🔑🔑🔑🔑🔑🔑🔑🔑"))
    }

    @Test
    fun readingAValueWrapsErrorsAndTheTwoSecondLimit() = runBlocking {
        val runner = ToolRunner()
        assertEquals(ToolValue.Ready("u_1"), runner.read(InfoValue { "u_1" }))
        assertEquals(ToolValue.Failed("Not signed in"), runner.read(InfoValue { error("Not signed in") }))
        assertEquals(ToolValue.Failed("Timed out"), runner.read(InfoValue { Thread.sleep(2_500).let { "late" } }))
    }
}
