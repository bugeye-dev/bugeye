@file:OptIn(BugeyeInternalApi::class)

package dev.bugeye.compat

import android.content.Context
import dev.bugeye.Bugeye
import dev.bugeye.BugeyeConfig
import dev.bugeye.BugeyeInternalApi
import dev.bugeye.BugeyeRuntime
import dev.bugeye.FlagsListener
import dev.bugeye.crashes.ErrorOutcome
import dev.bugeye.events.EventDelivery
import dev.bugeye.flags.Flag
import dev.bugeye.links.DevLink
import dev.bugeye.mocking.MockOutcome
import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture
import dev.bugeye.okhttp.BugeyeInterceptor
import dev.bugeye.startup.LaunchMetric
import dev.bugeye.webview.NavigationPhase
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Runs the interceptor on OkHttp 4.12, where `Response.body` is nullable, against a real server. */
class BugeyeInterceptorOnOkHttp4Test {

    private class RecordingRuntime : BugeyeRuntime {
        val exchanges = CopyOnWriteArrayList<HttpExchange>()

        override fun recordExchange(exchange: HttpExchange) {
            exchanges += exchange
        }

        override fun updateExchange(id: Long, transform: (HttpExchange) -> HttpExchange) {
            val index = exchanges.indexOfFirst { it.id == id }
            if (index >= 0) exchanges[index] = transform(exchanges[index])
        }

        override fun resolveMock(method: String, url: String, headers: List<Pair<String, String>>): MockOutcome? = null
        override fun configure(config: BugeyeConfig) = Unit
        override fun open(context: Context?) = Unit
        override fun close() = Unit
        override fun logEvent(
            name: String,
            properties: Map<String, Any?>,
            category: String?,
            source: String,
            meta: Map<String, Any?>,
            deliveries: List<EventDelivery>,
        ) = Unit
        override fun setGlobalProperties(properties: Map<String, Any?>) = Unit
        override fun registerFlags(flags: List<Flag>) = Unit
        override fun isEnabled(key: String): Boolean = false
        override fun setFlag(key: String, enabled: Boolean) = Unit
        override fun addFlagsListener(listener: FlagsListener): AutoCloseable = AutoCloseable { }
        override fun setLinks(links: List<DevLink>) = Unit
        override fun recordWebStorage(key: String, value: String, owner: Any?) = Unit
        override fun logError(throwable: Throwable, outcome: ErrorOutcome, message: String?) = Unit
        override fun leaveBreadcrumb(message: String) = Unit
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

    private val runtime = RecordingRuntime()
    private val server = MockWebServer()
    private val client = OkHttpClient.Builder().addInterceptor(BugeyeInterceptor()).build()

    @Before
    fun setUp() {
        server.start()
        Bugeye.attachRuntime(runtime)
    }

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun recordsTheCallAndPassesTheBodyThroughUntouched() {
        server.enqueue(MockResponse().setBody("""{"ok":true}""").addHeader("Content-Type", "application/json"))

        val body = client.newCall(Request.Builder().url(server.url("/ping")).build()).execute().use {
            it.body!!.string()
        }

        assertEquals("""{"ok":true}""", body)
        val exchange = runtime.exchanges.single()
        assertEquals("/ping", exchange.path)
        assertEquals(200, exchange.responseCode)
        assertEquals(BodyCapture.Captured("""{"ok":true}""", 11), exchange.responseBody)
    }

    @Test
    fun aChainThatEndsInAnErrorIsOnlyTheOriginalRequest() {
        // OkHttp 4 has no Call.addEventListener, so the hops before the error are lost.
        val closedPort = ServerSocket(0).use { it.localPort }
        server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "http://127.0.0.1:$closedPort/gone"))

        runCatching { client.newCall(Request.Builder().url(server.url("/start")).build()).execute().close() }

        val exchange = runtime.exchanges.single()
        assertEquals("/start", exchange.path)
        assertEquals(HttpExchange.State.FAILED, exchange.state)
    }

    @Test
    fun facadeReportsTheRuntimeAsInstalled() {
        assertTrue(Bugeye.isInstalled)
    }
}
