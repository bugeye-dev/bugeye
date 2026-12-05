package dev.bugeye.okhttp

import dev.bugeye.mocking.MockOutcome
import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture
import java.io.IOException
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BugeyeInterceptorTest {

    private class FakeHost : CaptureHost {
        val exchanges = CopyOnWriteArrayList<HttpExchange>()
        var mock: MockOutcome? = null
        override val isInstalled = true
        override fun resolveMock(method: String, url: String) = mock
        override fun record(exchange: HttpExchange) {
            exchanges += exchange
        }

        override fun update(id: Long, transform: (HttpExchange) -> HttpExchange) {
            val index = exchanges.indexOfFirst { it.id == id }
            if (index >= 0) exchanges[index] = transform(exchanges[index])
        }

        fun only(): HttpExchange = exchanges.single()
    }

    private val host = FakeHost()
    private val client = OkHttpClient.Builder().addInterceptor(BugeyeInterceptor(host)).build()
    private val server = MockWebServer()

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() = server.close()

    @Test
    fun trickledResponseReachesTheAppBeforeItEnds() {
        // A raw socket server that will not send the second chunk until the client has read the
        // first one: an interceptor that buffers ahead would deadlock here.
        val firstChunkRead = CountDownLatch(1)
        val socket = ServerSocket(0)
        val serverThread = thread {
            socket.accept().use { conn ->
                conn.getInputStream().bufferedReader().readLine()
                val out = conn.getOutputStream()
                fun chunk(text: String) {
                    out.write("${text.length.toString(16)}\r\n$text\r\n".toByteArray())
                    out.flush()
                }
                out.write(
                    "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nTransfer-Encoding: chunked\r\n\r\n".toByteArray()
                )
                chunk("data: one\n\n")
                firstChunkRead.await(5, TimeUnit.SECONDS)
                chunk("data: two\n\n")
                out.write("0\r\n\r\n".toByteArray())
                out.flush()
            }
        }

        client.newCall(Request.Builder().url("http://localhost:${socket.localPort}/").build()).execute().use { response ->
            val source = response.body.source()
            assertEquals("data: one", source.readUtf8Line())
            assertEquals(BodyCapture.Pending, host.only().responseBody)
            firstChunkRead.countDown()
            assertEquals("", source.readUtf8Line())
            assertEquals("data: two", source.readUtf8Line())
            assertEquals("", source.readUtf8Line())
            assertTrue(source.exhausted())
        }
        serverThread.join(5_000)
        socket.close()

        val body = host.only().responseBody as BodyCapture.Captured
        assertEquals("data: one\n\ndata: two\n\n", body.content)
        assertEquals(22L, body.byteCount)
    }

    @Test
    fun largeTextBodyIsDeliveredWholeAndCaptureIsTruncated() {
        val text = "a".repeat(MAX_CAPTURED_BODY_BYTES.toInt() + 12_345)
        server.enqueue(MockResponse.Builder().body(text).addHeader("Content-Type", "text/plain").build())

        val received = client.newCall(Request.Builder().url(server.url("/")).build()).execute()
            .use { it.body.string() }

        assertEquals(text, received)
        val capture = host.only().responseBody as BodyCapture.Truncated
        assertEquals(text.length.toLong(), capture.byteCount)
        assertEquals(MAX_CAPTURED_BODY_BYTES.toInt(), capture.content.length)
    }

    @Test
    fun smallJsonIsCaptured() {
        server.enqueue(MockResponse.Builder().body("""{"ok":true}""").addHeader("Content-Type", "application/json").build())
        client.newCall(Request.Builder().url(server.url("/x")).build()).execute().use { it.body.string() }

        val exchange = host.only()
        assertEquals(BodyCapture.Captured("""{"ok":true}""", 11), exchange.responseBody)
        assertEquals(200, exchange.responseCode)
        assertEquals("/x", exchange.path)
    }

    @Test
    fun binaryResponseIsStoredAsBinaryNotDecoded() {
        val bytes = ByteArray(2048) { (it * 7).toByte() }
        server.enqueue(
            MockResponse.Builder().body(okio.Buffer().write(bytes)).addHeader("Content-Type", "image/png").build()
        )
        val received = client.newCall(Request.Builder().url(server.url("/")).build()).execute()
            .use { it.body.bytes() }

        assertArrayEquals(bytes, received)
        assertEquals(BodyCapture.Binary(2048), host.only().responseBody)
    }

    @Test
    fun bodyClosedEarlyIsMarkedIncomplete() {
        server.enqueue(
            MockResponse.Builder().body("x".repeat(100_000)).addHeader("Content-Type", "text/plain").build()
        )
        client.newCall(Request.Builder().url(server.url("/")).build()).execute().use { response ->
            response.body.source().request(10)
        }
        assertTrue(host.only().responseBody is BodyCapture.Incomplete)
    }

    @Test
    fun oneShotRequestBodyIsSentIntactAndNotConsumed() {
        var writes = 0
        val body = object : RequestBody() {
            override fun contentType() = "text/plain".toMediaType()
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) {
                writes++
                sink.writeUtf8("one-shot payload")
            }
        }
        server.enqueue(MockResponse.Builder().build())
        client.newCall(Request.Builder().url(server.url("/")).post(body).build()).execute().close()

        assertEquals(1, writes)
        assertEquals("one-shot payload", server.takeRequest().body?.utf8())
        assertEquals(BodyCapture.NotReadable("streamed body"), host.only().requestBody)
    }

    @Test
    fun requestBodyIsCapturedWithItsContentType() {
        server.enqueue(MockResponse.Builder().build())
        val body = """{"a":1}""".toRequestBody("application/json".toMediaType())
        client.newCall(Request.Builder().url(server.url("/")).post(body).build()).execute().close()

        assertEquals("""{"a":1}""", server.takeRequest().body?.utf8())
        val exchange = host.only()
        assertEquals(BodyCapture.Captured("""{"a":1}""", 7), exchange.requestBody)
        assertEquals("application/json; charset=utf-8".substringBefore(";"), exchange.requestHeader("Content-Type")?.substringBefore(";"))
        assertEquals("7", exchange.requestHeader("Content-Length"))
    }

    @Test
    fun binaryRequestBodyIsNotDecoded() {
        server.enqueue(MockResponse.Builder().build())
        val body = ByteArray(64) { 0xFF.toByte() }.toRequestBody("application/octet-stream".toMediaType())
        client.newCall(Request.Builder().url(server.url("/")).post(body).build()).execute().close()
        assertEquals(BodyCapture.Binary(64), host.only().requestBody)
    }

    @Test
    fun failedCallIsRecordedAndStillThrows() {
        val dead = server.url("/")
        server.close()
        try {
            client.newCall(Request.Builder().url(dead).build()).execute()
            throw AssertionError("expected failure")
        } catch (_: IOException) {
        }
        assertTrue(host.only().error != null)
    }

    @Test
    fun cancelingStopsAMockDelay() {
        host.mock = MockOutcome.Respond(200, "{}", "application/json", delayMillis = 30_000)
        val call = client.newCall(Request.Builder().url(server.url("/")).build())
        thread { Thread.sleep(200); call.cancel() }
        val started = System.nanoTime()
        try {
            call.execute()
            throw AssertionError("expected cancellation")
        } catch (_: IOException) {
        }
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 5_000)
        assertFalse(host.exchanges.isEmpty())
    }

    @Test
    fun mockedResponseIsServedAndRecorded() {
        host.mock = MockOutcome.Respond(201, """{"m":1}""", "application/json", delayMillis = 0)
        val text = client.newCall(Request.Builder().url(server.url("/")).build()).execute().use { it.body.string() }
        assertEquals("""{"m":1}""", text)
        val exchange = host.only()
        assertTrue(exchange.mocked)
        assertEquals(BodyCapture.Captured("""{"m":1}""", 7), exchange.responseBody)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun uploadOfUnknownLengthIsNeverWrittenTwice() {
        var writes = 0
        val body = object : RequestBody() {
            override fun contentType() = "text/plain".toMediaType()
            override fun writeTo(sink: BufferedSink) {
                writes++
                sink.writeUtf8("chunked payload")
            }
        }
        server.enqueue(MockResponse.Builder().build())
        client.newCall(Request.Builder().url(server.url("/")).post(body).build()).execute().close()

        assertEquals(1, writes)
        assertEquals("chunked payload", server.takeRequest().body?.utf8())
        assertEquals(BodyCapture.NotReadable("streamed, unknown length"), host.only().requestBody)
    }

    @Test
    fun requestBodyIsCapturedBeforeTheCallIsSent() {
        // The recorded exchange exists only once the response headers are in, so a body that were
        // read after the call would be the response's problem; here the capture is complete as soon
        // as the exchange is, and the server saw the bytes once.
        server.enqueue(MockResponse.Builder().build())
        val body = "known".toRequestBody("text/plain".toMediaType())
        client.newCall(Request.Builder().url(server.url("/")).post(body).build()).execute().close()
        assertEquals(BodyCapture.Captured("known", 5), host.only().requestBody)
        assertEquals("known", server.takeRequest().body?.utf8())
    }

    @Test
    fun headAndNoContentResponsesAreNotLeftIncomplete() {
        server.enqueue(MockResponse.Builder().addHeader("Content-Length", "100").build())
        client.newCall(Request.Builder().url(server.url("/")).head().build()).execute().close()
        assertEquals(BodyCapture.Captured("", 0), host.exchanges[0].responseBody)

        server.enqueue(MockResponse.Builder().code(204).build())
        client.newCall(Request.Builder().url(server.url("/")).build()).execute().close()
        assertEquals(BodyCapture.Captured("", 0), host.exchanges[1].responseBody)

        server.enqueue(MockResponse.Builder().code(304).build())
        client.newCall(Request.Builder().url(server.url("/")).build()).execute().close()
        assertEquals(BodyCapture.Captured("", 0), host.exchanges[2].responseBody)
    }

    @Test
    fun midStreamFailureIsRecordedAsFailedWithThePartialBody() {
        val socket = ServerSocket(0)
        val serverThread = thread {
            socket.accept().use { conn ->
                conn.getInputStream().bufferedReader().readLine()
                conn.getOutputStream().apply {
                    write("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 100\r\n\r\npartial".toByteArray())
                    flush()
                }
            }
        }
        try {
            client.newCall(Request.Builder().url("http://localhost:${socket.localPort}/").build()).execute()
                .use { it.body.string() }
            throw AssertionError("expected failure")
        } catch (_: IOException) {
        }
        serverThread.join(5_000)
        socket.close()

        val exchange = host.only()
        assertTrue(exchange.error != null)
        assertTrue(exchange.isFailure)
        assertEquals(200, exchange.responseCode)
        assertEquals(BodyCapture.Incomplete("partial", 7), exchange.responseBody)
    }

    @Test
    fun durationCoversTheBodyAndTimeToHeadersIsKeptApart() {
        server.enqueue(
            MockResponse.Builder().body("late").addHeader("Content-Type", "text/plain")
                .bodyDelay(400, TimeUnit.MILLISECONDS).build()
        )
        client.newCall(Request.Builder().url(server.url("/")).build()).execute().use { it.body.string() }

        val exchange = host.only()
        assertTrue("total ${exchange.durationMillis}", exchange.durationMillis >= 350)
        assertTrue(
            "headers ${exchange.timeToHeadersMillis} total ${exchange.durationMillis}",
            exchange.timeToHeadersMillis < exchange.durationMillis - 300,
        )
    }

    @Test
    fun repeatedHeadersSurviveInOrder() {
        server.enqueue(
            MockResponse.Builder().addHeader("Set-Cookie", "a=1").addHeader("Set-Cookie", "b=2").build()
        )
        client.newCall(
            Request.Builder().url(server.url("/")).addHeader("X-Tag", "one").addHeader("X-Tag", "two").build()
        ).execute().close()

        val exchange = host.only()
        assertEquals(listOf("one", "two"), exchange.requestHeaders.filter { it.first == "X-Tag" }.map { it.second })
        assertEquals(
            listOf("a=1", "b=2"),
            exchange.responseHeaders.filter { it.first == "Set-Cookie" }.map { it.second },
        )
    }
}
