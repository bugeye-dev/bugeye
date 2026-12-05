package dev.bugeye

import android.content.Context
import dev.bugeye.crashes.CrashEntry
import dev.bugeye.crashes.ErrorOutcome
import dev.bugeye.events.EventDelivery
import dev.bugeye.flags.Flag
import dev.bugeye.links.DevLink
import dev.bugeye.mocking.MockOutcome
import dev.bugeye.network.HttpExchange
import dev.bugeye.startup.LaunchSample
import dev.bugeye.storage.PrefsSource
import dev.bugeye.webview.WebVisit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BugeyeFacadeTest {

    private class FakeRuntime : BugeyeRuntime {
        var receivedConfig: BugeyeConfig? = null
        val receivedFlags = mutableListOf<Flag>()
        var receivedLinks: List<DevLink>? = null
        var receivedPrefs: PrefsSource? = null
        val listeners = mutableListOf<FlagsListener>()
        var events = 0
        val crashes = mutableListOf<CrashEntry>()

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

        override fun logEvent(
            name: String,
            properties: Map<String, Any?>,
            category: String?,
            source: String,
            meta: Map<String, Any?>,
            deliveries: List<EventDelivery>,
        ) {
            events++
        }

        override fun isEnabled(flag: Flag): Boolean = false
        override fun isEnabled(key: String): Boolean = false
        override fun open(context: Context?) = Unit
        override fun recordExchange(exchange: HttpExchange) = Unit
        override fun updateExchange(id: Long, transform: (HttpExchange) -> HttpExchange) = Unit
        override fun resolveMock(method: String, url: String, headers: List<Pair<String, String>>): MockOutcome? = null
        override fun setGlobalProperties(properties: Map<String, Any?>) = Unit
        override fun logCrash(entry: CrashEntry) {
            crashes += entry
        }
        override fun setPrefsSource(source: PrefsSource) {
            receivedPrefs = source
        }
        override fun recordWebVisit(visit: WebVisit) = Unit
        override fun recordWebStorage(key: String, value: String) = Unit
        override fun recordWebNavigation(url: String, phase: WebVisit.Phase) = Unit
        override fun recordLaunchSample(sample: LaunchSample) = Unit
    }

    @Before
    fun resetFacade() = Bugeye.resetForTest(runtimePresent = true)

    @After
    fun cleanUp() = Bugeye.resetForTest(runtimePresent = true)

    @Test
    fun withoutARuntimeOnTheClasspathOnlyFlagDefaultsAreKept() {
        Bugeye.resetForTest(runtimePresent = false)
        val on = Flag(key = "on", title = "On", defaultEnabled = true)
        Bugeye.registerFlags(on, Flag(key = "off", title = "Off"))
        Bugeye.setLinks(listOf(DevLink("Home", "app://home")))
        Bugeye.setPrefsSource(object : PrefsSource {
            override fun snapshot() = emptyMap<String, Any>()
            override fun addListener(listener: (Map<String, Any>) -> Unit): AutoCloseable = AutoCloseable { }
            override fun put(key: String, value: Any) = Unit
            override fun remove(key: String) = Unit
            override fun clear() = Unit
        })
        val registration = Bugeye.addFlagsListener { }
        registration.close()

        // Defaults still answer.
        assertTrue(Bugeye.isEnabled(on))
        assertTrue(Bugeye.isEnabled("on"))
        assertFalse(Bugeye.isEnabled("off"))

        // Nothing else was retained: a runtime that attaches later hears of none of it.
        val runtime = FakeRuntime()
        Bugeye.attachRuntime(runtime)
        assertTrue(runtime.receivedFlags.isEmpty())
        assertNull(runtime.receivedLinks)
        assertNull(runtime.receivedPrefs)
        assertTrue(runtime.listeners.isEmpty())
    }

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

        val config = BugeyeConfig.Builder().badgeText("test").build()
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

    @Test
    fun logErrorRecordsAHandledErrorWithTheOutcomeAndMessage() {
        val runtime = FakeRuntime()
        Bugeye.attachRuntime(runtime)

        Bugeye.logError(IllegalStateException("original"))
        Bugeye.logError(IllegalStateException("original"), ErrorOutcome.SUPPRESSED, message = "while syncing")

        val (reported, suppressed) = runtime.crashes
        assertEquals(CrashEntry.Kind.HANDLED, reported.kind)
        assertEquals(CrashEntry.Outcome.REPORTED, reported.outcome)
        assertEquals("original", reported.message)
        assertEquals("IllegalStateException", reported.type)
        assertEquals(CrashEntry.Outcome.SUPPRESSED, suppressed.outcome)
        assertEquals("while syncing", suppressed.message)
    }
}
