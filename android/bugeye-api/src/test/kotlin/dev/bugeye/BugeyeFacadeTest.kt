package dev.bugeye

import android.content.Context
import dev.bugeye.crashes.CrashEntry
import dev.bugeye.events.EventEntry
import dev.bugeye.flags.Flag
import dev.bugeye.links.DevLink
import dev.bugeye.mocking.MockOutcome
import dev.bugeye.network.HttpExchange
import dev.bugeye.startup.LaunchSample
import dev.bugeye.storage.PrefsSource
import dev.bugeye.webview.WebVisit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BugeyeFacadeTest {

    private class FakeRuntime : BugeyeRuntime {
        var receivedConfig: BugeyeConfig? = null
        val receivedFlags = mutableListOf<Flag>()
        var receivedLinks: List<DevLink>? = null
        val listeners = mutableListOf<FlagsListener>()
        var events = 0

        override fun configure(config: BugeyeConfig) {
            receivedConfig = config
        }

        override fun registerFlags(flags: List<Flag>) {
            receivedFlags += flags
        }

        override fun setLinks(links: List<DevLink>) {
            receivedLinks = links
        }

        override fun addFlagsListener(listener: FlagsListener): AutoCloseable {
            listeners += listener
            return AutoCloseable { listeners -= listener }
        }

        override fun logEvent(entry: EventEntry) {
            events++
        }

        override fun isEnabled(flag: Flag): Boolean = false
        override fun isEnabled(key: String): Boolean = false
        override fun open(context: Context?) = Unit
        override fun recordExchange(exchange: HttpExchange) = Unit
        override fun updateExchange(id: Long, transform: (HttpExchange) -> HttpExchange) = Unit
        override fun resolveMock(method: String, url: String, headers: List<Pair<String, String>>): MockOutcome? = null
        override fun setGlobalProperties(properties: Map<String, String>) = Unit
        override fun logCrash(entry: CrashEntry) = Unit
        override fun setPrefsSource(source: PrefsSource) = Unit
        override fun recordWebVisit(visit: WebVisit) = Unit
        override fun recordWebStorage(key: String, value: String) = Unit
        override fun recordWebNavigation(url: String, phase: WebVisit.Phase) = Unit
        override fun recordLaunchSample(sample: LaunchSample) = Unit
    }

    // The facade is a process-wide singleton, so the before and after of attaching live in one test.
    @Test
    fun isInertWithoutARuntimeAndReplaysRegistrationsOnAttach() {
        val on = Flag(key = "on", title = "On", defaultEnabled = true)
        val off = Flag(key = "off", title = "Off")

        assertFalse(Bugeye.isInstalled)
        Bugeye.logEvent("ignored")
        assertNull(Bugeye.resolveMock("GET", "https://example.com"))
        Bugeye.registerFlags(on, off)
        assertTrue(Bugeye.isEnabled(on))
        assertFalse(Bugeye.isEnabled(off))
        assertTrue(Bugeye.isEnabled("on"))
        assertFalse(Bugeye.isEnabled("unknown"))

        val config = BugeyeConfig(buildLabel = "test")
        Bugeye.configure(config)
        Bugeye.setLinks(listOf(DevLink("Home", "app://home")))
        val listener = FlagsListener { }
        val registration = Bugeye.addFlagsListener(listener)

        val runtime = FakeRuntime()
        Bugeye.attachRuntime(runtime)

        assertTrue(Bugeye.isInstalled)
        assertEquals(config, runtime.receivedConfig)
        assertEquals(listOf(on, off), runtime.receivedFlags)
        assertEquals(listOf(DevLink("Home", "app://home")), runtime.receivedLinks)
        assertEquals(listOf(listener), runtime.listeners)

        registration.close()
        assertTrue(runtime.listeners.isEmpty())

        Bugeye.logEvent("recorded")
        assertEquals(1, runtime.events)
    }
}
