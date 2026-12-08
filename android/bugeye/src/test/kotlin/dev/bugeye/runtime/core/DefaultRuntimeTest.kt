package dev.bugeye.runtime.core

import android.content.Context
import dev.bugeye.BugeyeConfig
import dev.bugeye.crashes.ErrorOutcome
import dev.bugeye.mocking.MockOutcome
import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture
import dev.bugeye.preferences.PreferenceStore
import dev.bugeye.runtime.crashes.CrashEntry
import dev.bugeye.runtime.crashes.CrashLog
import dev.bugeye.runtime.events.EventEntry
import dev.bugeye.runtime.events.JsonValue
import dev.bugeye.runtime.flags.FlagBoard
import dev.bugeye.runtime.mocking.MockBook
import dev.bugeye.runtime.mocking.MockMatchType
import dev.bugeye.runtime.mocking.MockRule
import dev.bugeye.runtime.persist.StorageDir
import dev.bugeye.runtime.persist.settle
import dev.bugeye.runtime.startup.LaunchSample
import dev.bugeye.runtime.webview.WebVisit
import dev.bugeye.webview.NavigationPhase
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DefaultRuntimeTest {

    @get:Rule
    val folder = TemporaryFolder()

    private class FakeHub : RuntimeHub {
        val calls = CopyOnWriteArrayList<String>()
        var started = 0
        var configApplied = 0
        var onStart: () -> Unit = {}

        override fun start() {
            started++
            onStart()
        }

        override fun applyConfig() {
            configApplied++
        }

        override fun open(context: Context?) = Unit
        override fun close() = Unit
        override fun recordExchange(exchange: HttpExchange) {
            calls += "exchange:${exchange.id}"
        }

        override fun updateExchange(id: Long, transform: (HttpExchange) -> HttpExchange) {
            calls += "update:$id"
        }

        override fun logEvent(entry: EventEntry) {
            calls += "event:${entry.name}"
        }

        override fun setGlobalProperties(properties: Map<String, JsonValue>) = Unit
        val crashes = mutableListOf<CrashEntry>()

        override fun logCrash(entry: CrashEntry) {
            crashes += entry
        }

        override fun recordLaunchSample(sample: LaunchSample) = Unit
        override fun recordWebVisit(visit: WebVisit) = Unit
        override fun recordWebStorage(key: String, value: String, owner: Any?) = Unit
        override fun recordWebNavigation(url: String, phase: NavigationPhase, owner: Any?) = Unit
    }

    private fun state(): RuntimeState {
        val dir = StorageDir { folder.root }
        return RuntimeState(FlagBoard(dir), MockBook(dir), CrashLog(dir))
    }

    private fun runtime(hub: FakeHub = FakeHub(), state: RuntimeState = state()) = DefaultRuntime(state) { hub } to hub

    private fun exchange(id: Long, body: String = "") = HttpExchange(
        id = id, startedAtMillis = 0, method = "GET", url = "https://x.test/", host = "x.test", path = "/",
        requestHeaders = emptyList(), requestBody = BodyCapture.Absent, responseCode = 200,
        responseMessage = "OK", responseHeaders = emptyList(),
        responseBody = BodyCapture.Captured(
            body,
            body.length.toLong(),
        ),
        durationMillis = 1,
    )

    private class NamedStore(override val name: String) : PreferenceStore {
        override val kind = "DataStore"
        override fun observe(listener: (Map<String, Any>) -> Unit) = AutoCloseable { }
        override suspend fun put(key: String, value: Any) = Unit
        override suspend fun remove(key: String) = Unit
        override suspend fun clear() = Unit
    }

    @Test
    fun aNameRegisteredAgainReplacesItsStoreAndTheSameStoreIsKeptOnce() {
        val (runtime, _) = runtime()
        val first = NamedStore("settings")
        val account = NamedStore("account")
        val second = NamedStore("settings")

        runtime.registerPreferenceStore(first)
        runtime.registerPreferenceStore(account)
        runtime.registerPreferenceStore(account)
        assertEquals(listOf(first, account), runtime.state.preferenceStores.value)

        runtime.registerPreferenceStore(second)
        assertEquals(listOf(account, second), runtime.state.preferenceStores.value)
    }

    @Test
    fun callsBeforeStartAreReplayedInOrder() {
        val (runtime, hub) = runtime()
        runtime.recordExchange(exchange(1))
        runtime.updateExchange(1) { it }
        runtime.logEvent("e", emptyMap(), null, "app", emptyMap(), emptyList())
        runtime.recordExchange(exchange(2))
        assertTrue(hub.calls.isEmpty())

        runtime.start()
        assertEquals(listOf("exchange:1", "update:1", "event:e", "exchange:2"), hub.calls.toList())

        runtime.recordExchange(exchange(3))
        assertEquals("exchange:3", hub.calls.last())
    }

    @Test
    fun theBufferKeepsTheNewest256AndDropsTheOldest() {
        val (runtime, hub) = runtime()
        repeat(300) { runtime.recordExchange(exchange(it.toLong())) }
        runtime.start()

        assertEquals(256, hub.calls.size)
        assertEquals("exchange:44", hub.calls.first())
        assertEquals("exchange:299", hub.calls.last())
    }

    @Test
    fun anUpdateWhoseRecordWasDroppedStillReachesTheHub() {
        val (runtime, hub) = runtime()
        runtime.recordExchange(exchange(1))
        repeat(256) { runtime.logEvent("e$it", emptyMap(), null, "app", emptyMap(), emptyList()) }
        runtime.updateExchange(1) { it }
        runtime.start()

        assertEquals(256, hub.calls.size)
        assertEquals("update:1", hub.calls.last())
        assertTrue("exchange:1" !in hub.calls)
    }

    @Test
    fun theBufferIsAlsoBoundedByTheSizeOfWhatItHolds() {
        val (runtime, hub) = runtime()
        val big = "x".repeat(10 * 1024 * 1024)
        repeat(5) { runtime.recordExchange(exchange(it.toLong(), big)) }
        runtime.start()

        // 32 Mi characters of budget: three 10 Mi bodies fit, the two oldest are gone.
        assertEquals(listOf("exchange:2", "exchange:3", "exchange:4"), hub.calls.toList())
    }

    @Test
    fun twoThreadsRacingStartBuildTheHubOnce() {
        var built = 0
        val hub = FakeHub()
        val runtime = DefaultRuntime(state()) {
            built++
            hub
        }
        val go = CountDownLatch(1)
        val done = CountDownLatch(2)
        repeat(2) {
            thread {
                go.await()
                runtime.start()
                done.countDown()
            }
        }
        go.countDown()
        assertTrue(done.await(30, TimeUnit.SECONDS))
        assertEquals(1, built)
        assertEquals(1, hub.started)
    }

    @Test
    fun aCallArrivingDuringTheReplayIsDeliveredAfterTheBacklog() {
        val hub = FakeHub()
        lateinit var runtime: DefaultRuntime
        // Fired from inside the replay of call 1: it must queue behind it, neither overtaking nor lost.
        val reentrant = object : RuntimeHub by hub {
            override fun recordExchange(exchange: HttpExchange) {
                hub.recordExchange(exchange)
                if (exchange.id == 1L) runtime.recordExchange(exchange(2))
            }
        }
        runtime = DefaultRuntime(state()) { reentrant }
        runtime.recordExchange(exchange(1))
        runtime.start()
        runtime.recordExchange(exchange(3))

        assertEquals(listOf("exchange:1", "exchange:2", "exchange:3"), hub.calls.toList())
    }

    @Test
    fun aConfigureThatRacesTheStartIsStillApplied() {
        val hub = FakeHub()
        val runtime = DefaultRuntime(state()) { hub }
        hub.onStart = { runtime.configure(BugeyeConfig.Builder().badgeText("late").build()) }
        runtime.start()
        assertEquals(1, hub.configApplied)
    }

    @Test
    fun aMockAppliesToACallMadeBeforeTheHubStarts() {
        val state = state()
        val rule = MockRule(
            name = "splash",
            match = MockRule.Match(url = MockRule.UrlMatch(MockMatchType.CONTAINS, "/config")),
            action = MockRule.Action.Passthrough,
        )
        state.mockBook.upsert(rule)
        settle()
        val (runtime, _) = runtime(state = state)

        val outcome = runtime.resolveMock("GET", "https://api.example.com/config", emptyList())
        assertNotNull(outcome)
        assertTrue(outcome is MockOutcome.Passthrough)
        assertNull(runtime.resolveMock("GET", "https://api.example.com/other", emptyList()))
    }

    @Test
    fun logErrorAndBreadcrumbBecomeCrashEntriesOnTheCallingThread() {
        val (runtime, hub) = runtime()
        runtime.start()

        runtime.logError(IllegalStateException("bad"), ErrorOutcome.SUPPRESSED, "while syncing")
        runtime.leaveBreadcrumb("opened cart")

        val (error, breadcrumb) = hub.crashes
        assertEquals(CrashEntry.Kind.HANDLED, error.kind)
        assertEquals(CrashEntry.Outcome.SUPPRESSED, error.outcome)
        assertEquals("IllegalStateException", error.type)
        assertEquals("while syncing", error.message)
        assertEquals(Thread.currentThread().name, error.threadName)
        assertEquals(CrashEntry.Kind.BREADCRUMB, breadcrumb.kind)
        assertEquals("opened cart", breadcrumb.message)
    }
}
