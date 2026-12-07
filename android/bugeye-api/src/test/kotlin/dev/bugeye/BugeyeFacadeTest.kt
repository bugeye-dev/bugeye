package dev.bugeye

import android.app.Activity
import android.content.Context
import dev.bugeye.crashes.ErrorOutcome
import dev.bugeye.events.EventDelivery
import dev.bugeye.flags.Flag
import dev.bugeye.links.DevLink
import dev.bugeye.mocking.MockOutcome
import dev.bugeye.network.HttpExchange
import dev.bugeye.preferences.PreferenceStore
import dev.bugeye.startup.LaunchMetric
import dev.bugeye.startup.LaunchTimer
import dev.bugeye.webview.NavigationPhase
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
        val listeners = mutableListOf<FlagsListener>()
        var events = 0
        var closed = 0
        val flagSets = mutableListOf<Pair<String, Boolean>>()
        val errors = mutableListOf<Triple<Throwable, ErrorOutcome, String?>>()
        val breadcrumbs = mutableListOf<String>()
        val stores = mutableListOf<PreferenceStore>()

        override fun registerPreferenceStore(store: PreferenceStore) {
            stores += store
        }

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

        override fun isEnabled(key: String): Boolean = false
        override fun setFlag(key: String, enabled: Boolean) {
            flagSets += key to enabled
        }
        override fun open(context: Context?) = Unit
        override fun close() {
            closed++
        }
        override fun recordExchange(exchange: HttpExchange) = Unit
        override fun updateExchange(id: Long, transform: (HttpExchange) -> HttpExchange) = Unit
        override fun resolveMock(method: String, url: String, headers: List<Pair<String, String>>): MockOutcome? = null
        override fun setGlobalProperties(properties: Map<String, Any?>) = Unit
        override fun recordWebStorage(key: String, value: String, owner: Any?) = Unit
        override fun logError(throwable: Throwable, outcome: ErrorOutcome, message: String?) {
            errors += Triple(throwable, outcome, message)
        }
        override fun leaveBreadcrumb(message: String) {
            breadcrumbs += message
        }
        override fun recordWebVisit(
            title: String,
            requestedUrl: String,
            loadedUrl: String,
            authToken: String,
            payload: String?,
            attributes: Map<String, String>,
        ) = Unit
        override fun recordWebStorageCleared(owner: Any?) = Unit
        override fun recordWebNavigation(url: String, phase: NavigationPhase, owner: Any?) = Unit
        override fun recordLaunchSample(metric: LaunchMetric, durationMillis: Long) = Unit
    }

    private class NamedStore(override val name: String) : PreferenceStore {
        override val kind = "Test"
        override fun observe(listener: (Map<String, Any>) -> Unit) = AutoCloseable { }
        override suspend fun put(key: String, value: Any) = Unit
        override suspend fun remove(key: String) = Unit
        override suspend fun clear() = Unit
    }

    @Before
    fun resetFacade() {
        Bugeye.resetForTest(runtimePresent = true)
        LaunchTimer.resetForTest()
        LaunchTimer.firstFrameWaiter = { _, onFrame -> onFrame() }
    }

    @After
    fun cleanUp() {
        Bugeye.resetForTest(runtimePresent = true)
        LaunchTimer.resetForTest()
    }

    @Test
    fun withoutARuntimeOnTheClasspathOnlyFlagDefaultsAreKept() {
        Bugeye.resetForTest(runtimePresent = false)
        val on = Flag(key = "on", title = "On", defaultEnabled = true)
        Bugeye.registerFlags(on, Flag(key = "off", title = "Off"))
        Bugeye.setLinks(listOf(DevLink("Home", "app://home")))
        val registration = Bugeye.addFlagsListener { }
        registration.close()
        Bugeye.registerPreferenceStore(NamedStore("settings"))

        assertTrue(Bugeye.isEnabled(on.key))
        assertTrue(Bugeye.isEnabled("on"))
        assertFalse(Bugeye.isEnabled("off"))

        val runtime = FakeRuntime()
        Bugeye.attachRuntime(runtime)
        assertTrue(runtime.receivedFlags.isEmpty())
        assertNull(runtime.receivedLinks)
        assertTrue(runtime.listeners.isEmpty())
        assertTrue(runtime.stores.isEmpty())
    }

    @Test
    fun isInertWithoutARuntimeAndReplaysRegistrationsOnAttach() {
        val on = Flag(key = "on", title = "On", defaultEnabled = true)
        val off = Flag(key = "off", title = "Off")

        assertFalse(Bugeye.isInstalled)
        Bugeye.logEvent("ignored")
        assertNull(Bugeye.resolveMock("GET", "https://example.com"))
        Bugeye.registerFlags(on, off)
        assertTrue(Bugeye.isEnabled(on.key))
        assertFalse(Bugeye.isEnabled(off.key))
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
    fun storesRegisteredBeforeAttachAreReplayedOncePerName() {
        val replaced = NamedStore("settings")
        val settings = NamedStore("settings")
        val session = NamedStore("session")
        Bugeye.registerPreferenceStore(replaced)
        Bugeye.registerPreferenceStore(settings)
        Bugeye.registerPreferenceStore(session)

        val runtime = FakeRuntime()
        Bugeye.attachRuntime(runtime)
        assertEquals(listOf(settings, session), runtime.stores)

        val later = NamedStore("later")
        Bugeye.registerPreferenceStore(later)
        assertEquals(later, runtime.stores.last())
    }

    @Test
    fun logErrorPassesTheThrowableOutcomeAndMessage() {
        val runtime = FakeRuntime()
        Bugeye.attachRuntime(runtime)
        val error = IllegalStateException("original")

        Bugeye.logError(error)
        Bugeye.logError(error, ErrorOutcome.SUPPRESSED, message = "while syncing")
        Bugeye.leaveBreadcrumb("opened cart")

        assertEquals(
            listOf(Triple(error, ErrorOutcome.REPORTED, null), Triple(error, ErrorOutcome.SUPPRESSED, "while syncing")),
            runtime.errors,
        )
        assertEquals(listOf("opened cart"), runtime.breadcrumbs)
    }

    @Test
    fun setFlagBeforeTheRuntimeAttachesIsReplayedOnAttach() {
        Bugeye.setFlag("early", true)
        val runtime = FakeRuntime()
        Bugeye.attachRuntime(runtime)
        Bugeye.setFlag("late", false)

        assertEquals(listOf("early" to true, "late" to false), runtime.flagSets)
    }

    @Test
    fun setFlagIsIgnoredWithoutARuntimeOnTheClasspath() {
        Bugeye.resetForTest(runtimePresent = false)
        Bugeye.setFlag("x", true)
        val runtime = FakeRuntime()
        Bugeye.attachRuntime(runtime)

        assertTrue(runtime.flagSets.isEmpty())
    }

    @Test
    fun closeReachesTheRuntimeAndTheVersionIsSet() {
        val runtime = FakeRuntime()
        Bugeye.close()
        Bugeye.attachRuntime(runtime)
        Bugeye.close()

        assertEquals(1, runtime.closed)
        assertTrue(Bugeye.version.isNotEmpty())
        assertFalse(Bugeye.version.endsWith("-SNAPSHOT"))
    }

    private class CountingActivity : Activity() {
        var reported = 0

        override fun reportFullyDrawn() {
            reported++
        }
    }

    @Test
    fun markFullyDrawnDoesNotTouchTheActivityWithoutARuntime() {
        Bugeye.resetForTest(runtimePresent = false)
        val activity = CountingActivity()
        Bugeye.markFullyDrawn(activity)

        assertEquals(0, activity.reported)
    }

    @Test
    fun markFullyDrawnReportsToPlayOnceWithTheRuntime() {
        val activity = CountingActivity()
        Bugeye.markFullyDrawn(activity)
        Bugeye.markFullyDrawn(activity)

        assertEquals(1, activity.reported)
    }
}
