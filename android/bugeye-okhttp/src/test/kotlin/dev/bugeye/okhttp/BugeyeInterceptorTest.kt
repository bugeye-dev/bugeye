package dev.bugeye.okhttp

import dev.bugeye.mocking.FailKind
import dev.bugeye.mocking.MockAction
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
        var onResolve: (() -> Unit)? = null
        val asked = CopyOnWriteArrayList<List<Pair<String, String>>>()
        val askedUrls = CopyOnWriteArrayList<String>()
        override val isInstalled = true
        override fun resolveMock(method: String, url: String, headers: List<Pair<String, String>>): MockOutcome? {
            asked += headers
            askedUrls += url
            onResolve?.invoke()
            return mock
        }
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
        // Server holds chunk two until chunk one is read, so a buffering interceptor deadlocks.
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
        assertEquals(BodyCapture.Binary(2048, okio.Buffer().write(bytes).readByteString().base64()), host.only().responseBody)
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
    fun aFormBodyReachesLaterInterceptorsAsTheSameObject() {
        var seen: RequestBody? = null
        val signing = OkHttpClient.Builder()
            .addInterceptor(BugeyeInterceptor(host))
            .addInterceptor { chain ->
                seen = chain.request().body
                chain.proceed(chain.request())
            }
            .build()
        server.enqueue(MockResponse.Builder().build())
        val form = okhttp3.FormBody.Builder().add("a", "1").add("b", "xy").build()
        signing.newCall(Request.Builder().url(server.url("/")).post(form).build()).execute().close()

        assertTrue(seen === form)
        assertEquals("a=1&b=xy", server.takeRequest().body?.utf8())
        assertEquals(BodyCapture.Captured("a=1&b=xy", 8), host.only().requestBody)
    }

    @Test
    fun binaryRequestBodyIsNotDecoded() {
        server.enqueue(MockResponse.Builder().build())
        val body = ByteArray(64) { 0xFF.toByte() }.toRequestBody("application/octet-stream".toMediaType())
        client.newCall(Request.Builder().url(server.url("/")).post(body).build()).execute().close()
        assertEquals(BodyCapture.Binary(64, okio.Buffer().write(ByteArray(64) { 0xFF.toByte() }).readByteString().base64()), host.only().requestBody)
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
        host.mock = MockOutcome.Respond(200, listOf("Content-Type" to "application/json"), "e30=", delayMillis = 30_000, ruleId = "r", ruleName = "n")
        val call = client.newCall(Request.Builder().url(server.url("/")).build())
        host.onResolve = { call.cancel() }
        try {
            call.execute()
            throw AssertionError("expected cancellation")
        } catch (_: IOException) {
        }
        assertFalse(host.exchanges.isEmpty())
    }

    @Test
    fun mockedResponseIsServedAndRecorded() {
        host.mock = MockOutcome.Respond(201, listOf("Content-Type" to "application/json"), "eyJtIjoxfQ==", delayMillis = 0, ruleId = "r", ruleName = "n")
        val text = client.newCall(Request.Builder().url(server.url("/")).build()).execute().use { it.body.string() }
        assertEquals("""{"m":1}""", text)
        val exchange = host.only()
        assertEquals(MockAction.RESPOND, exchange.mock?.action)
        assertEquals(BodyCapture.Captured("""{"m":1}""", 7), exchange.responseBody)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun aMockedResponseSendsOnlyItsOwnHeadersInOrder() {
        host.mock = MockOutcome.Respond(
            200,
            listOf("Set-Cookie" to "a=1", "X-Mock" to "yes", "Set-Cookie" to "b=2"),
            "aGk=",
            delayMillis = 0,
            ruleId = "r", ruleName = "n",
        )
        client.newCall(Request.Builder().url(server.url("/")).build()).execute().use { response ->
            assertEquals(listOf("a=1", "b=2"), response.headers("Set-Cookie"))
            assertEquals("yes", response.header("X-Mock"))
            assertEquals(null, response.header("Content-Type"))
            assertEquals("hi", response.body.string())
        }
        assertEquals(listOf("Set-Cookie" to "a=1", "X-Mock" to "yes", "Set-Cookie" to "b=2"), host.only().responseHeaders)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun aMockHeaderOkHttpRejectsIsDroppedAndTheMockStillServed() {
        for (bad in listOf("X-Name" to "caf\u00e9", "X-Price" to "\u20b9 5", "X-Line" to "a\nb", "Bad Name" to "v", "" to "v")) {
            host.mock = MockOutcome.Respond(
                200, listOf("X-Ok" to "yes", bad), "aGk=", delayMillis = 0, ruleId = "r", ruleName = "n",
            )
            client.newCall(Request.Builder().url(server.url("/")).build()).execute().use { response ->
                assertEquals(bad.toString(), "yes", response.header("X-Ok"))
                assertEquals(bad.toString(), null, response.header(bad.first.ifEmpty { "x" }))
                assertEquals("hi", response.body.string())
            }
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun aBase64BodyIsServedAsBytesAndABinaryOneIsOnlySizedInTheLog() {
        val bytes = byteArrayOf(0, 1, 2, -1, -2, 3)
        host.mock = MockOutcome.Respond(
            200,
            listOf("Content-Type" to "application/octet-stream"),
            okio.ByteString.of(*bytes).base64(),
            delayMillis = 0,
            ruleId = "r", ruleName = "n",
        )
        client.newCall(Request.Builder().url(server.url("/")).build()).execute().use { assertArrayEquals(bytes, it.body.bytes()) }
        assertEquals(BodyCapture.Binary(6, host.only().responseBody.let { (it as BodyCapture.Binary).base64 }), host.only().responseBody)
    }

    @Test
    fun aTextBodyIsLoggedAsTextWithItsByteCount() {
        host.mock = MockOutcome.Respond(200, listOf("Content-Type" to "text/plain; charset=utf-8"), okio.Buffer().writeUtf8("héllo").readByteString().base64(), 0, ruleId = "r", ruleName = "n")
        client.newCall(Request.Builder().url(server.url("/")).build()).execute().use { assertEquals("héllo", it.body.string()) }
        assertEquals(BodyCapture.Captured("héllo", 6), host.only().responseBody)
    }

    @Test
    fun theRequestHeadersAsSentAreOfferedToTheRules() {
        host.mock = MockOutcome.Passthrough(0, ruleId = "r", ruleName = "n")
        server.enqueue(MockResponse.Builder().build())
        val request = Request.Builder().url(server.url("/")).header("X-Test", "1").post("{}".toRequestBody("application/json".toMediaType())).build()
        client.newCall(request).execute().close()
        val offered = host.asked.single()
        assertTrue(offered.contains("X-Test" to "1"))
        assertTrue(offered.any { it.first.equals("Content-Type", ignoreCase = true) })
    }

    @Test
    fun passthroughWithADelayWaitsThenReachesTheNetwork() {
        host.mock = MockOutcome.Passthrough(delayMillis = 300, ruleId = "r", ruleName = "n")
        server.enqueue(MockResponse.Builder().body("real").build())
        val started = System.nanoTime()
        val text = client.newCall(Request.Builder().url(server.url("/")).build()).execute().use { it.body.string() }
        val tookMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
        assertEquals("real", text)
        assertTrue("took $tookMs ms", tookMs >= 290)
        assertEquals(1, server.requestCount)
        assertEquals(MockAction.PASSTHROUGH, host.only().mock?.action)
    }

    @Test
    fun cancelingStopsAPassthroughDelay() {
        host.mock = MockOutcome.Passthrough(delayMillis = 30_000, ruleId = "r", ruleName = "n")
        val call = client.newCall(Request.Builder().url(server.url("/")).build())
        host.onResolve = { call.cancel() }
        try {
            call.execute()
            throw AssertionError("expected cancellation")
        } catch (_: IOException) {
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun everyFailKindThrowsItsSpecException() {
        val table = mapOf(
            FailKind.TIMEOUT to java.net.SocketTimeoutException::class.java,
            FailKind.OFFLINE to java.net.ConnectException::class.java,
            FailKind.CONNECTION_LOST to java.net.SocketException::class.java,
            FailKind.CANNOT_CONNECT to java.net.ConnectException::class.java,
            FailKind.DNS_FAILURE to java.net.UnknownHostException::class.java,
            FailKind.TLS to javax.net.ssl.SSLHandshakeException::class.java,
            FailKind.CANCELLED to IOException::class.java,
            FailKind.CUSTOM to IOException::class.java,
        )
        assertEquals(FailKind.entries.toSet(), table.keys)
        for ((kind, type) in table) {
            host.exchanges.clear()
            host.mock = MockOutcome.Fail(kind, message = if (kind == FailKind.CUSTOM) "boom" else null, delayMillis = 0, ruleId = "r", ruleName = "n")
            val thrown = try {
                client.newCall(Request.Builder().url(server.url("/")).build()).execute().close()
                throw AssertionError("expected $kind to fail")
            } catch (e: IOException) {
                e
            }
            assertEquals("$kind", type, thrown.javaClass)
            assertEquals(MockAction.FAIL, host.only().mock?.action)
            assertTrue(host.only().error!!.startsWith(type.simpleName))
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun theFailMessagesFollowTheSpecTable() {
        assertEquals("Network is unreachable", MockFailures.exception(FailKind.OFFLINE, null).message)
        assertEquals("Connection reset", MockFailures.exception(FailKind.CONNECTION_LOST, null).message)
        assertEquals("Failed to connect", MockFailures.exception(FailKind.CANNOT_CONNECT, null).message)
        assertEquals("Canceled", MockFailures.exception(FailKind.CANCELLED, null).message)
        assertEquals("boom", MockFailures.exception(FailKind.CUSTOM, "boom").message)
        assertEquals("slow", MockFailures.exception(FailKind.TIMEOUT, "slow").message)
        assertEquals("nope", MockFailures.exception(FailKind.DNS_FAILURE, "nope").message)
    }

    @Test
    fun aFailureAfterADelayIsStillDelayed() {
        host.mock = MockOutcome.Fail(FailKind.TIMEOUT, null, delayMillis = 250, ruleId = "r", ruleName = "n")
        val started = System.nanoTime()
        try {
            client.newCall(Request.Builder().url(server.url("/")).build()).execute().close()
            throw AssertionError("expected a failure")
        } catch (_: java.net.SocketTimeoutException) {
        }
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) >= 240)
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
        assertEquals(BodyCapture.Captured("chunked payload", 15), host.only().requestBody)
    }

    @Test
    fun requestBodyIsCapturedBeforeTheCallIsSent() {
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
        assertEquals(HttpExchange.State.FAILED, exchange.state)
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

    @Test
    fun singlePassBodyNotFlaggedOneShotReachesTheServerIntact() {
        val stream = java.io.ByteArrayInputStream("hello world!".toByteArray())
        val body = object : RequestBody() {
            override fun contentType() = "text/plain".toMediaType()
            override fun contentLength() = 12L
            override fun writeTo(sink: BufferedSink) {
                sink.write(stream.readBytes())
            }
        }
        server.enqueue(MockResponse.Builder().build())
        client.newCall(Request.Builder().url(server.url("/")).post(body).build()).execute().close()

        assertEquals("hello world!", server.takeRequest().body?.utf8())
        assertEquals(BodyCapture.Captured("hello world!", 12), host.only().requestBody)
    }

    @Test
    fun uploadProgressIsReportedOnce() {
        val reported = mutableListOf<Long>()
        val payload = "p".repeat(20_000)
        val body = object : RequestBody() {
            override fun contentType() = "text/plain".toMediaType()
            override fun contentLength() = payload.length.toLong()
            override fun writeTo(sink: BufferedSink) {
                var written = 0L
                val source = okio.Buffer().writeUtf8(payload)
                while (!source.exhausted()) {
                    val n = source.read(sink.buffer, 4_096)
                    sink.emit()
                    written += n
                    reported += written
                }
            }
        }
        server.enqueue(MockResponse.Builder().build())
        client.newCall(Request.Builder().url(server.url("/")).post(body).build()).execute().close()

        assertEquals(5, reported.size)
        assertEquals(20_000L, reported.last())
        assertEquals(payload, server.takeRequest().body?.utf8())
        assertEquals(BodyCapture.Captured(payload, 20_000), host.only().requestBody)
    }

    @Test
    fun requestThatFailsBeforeTheBodyIsWrittenRecordsNotSent() {
        val dead = server.url("/")
        server.close()
        var writes = 0
        val body = object : RequestBody() {
            override fun contentType() = "text/plain".toMediaType()
            override fun writeTo(sink: BufferedSink) {
                writes++
                sink.writeUtf8("never")
            }
        }
        try {
            client.newCall(Request.Builder().url(dead).post(body).build()).execute()
            throw AssertionError("expected failure")
        } catch (_: IOException) {
        }
        assertEquals(0, writes)
        assertEquals(BodyCapture.NotReadable("not sent"), host.only().requestBody)
    }

    @Test
    fun aMockedCallNeverSendsItsBodyButLogsIt() {
        host.mock = MockOutcome.Respond(code = 200, headers = emptyList(), bodyBase64 = "", delayMillis = 0, ruleId = "r", ruleName = "n")
        val body = """{"order":1}""".toRequestBody("application/json".toMediaType())
        client.newCall(Request.Builder().url(server.url("/")).post(body).build()).execute().close()
        assertEquals(0, server.requestCount)
        assertEquals(BodyCapture.Captured("""{"order":1}""", 11), host.only().requestBody)
    }

    @Test
    fun aMockedFailureStillLogsTheRequestBody() {
        host.mock = MockOutcome.Fail(FailKind.TIMEOUT, null, delayMillis = 0, ruleId = "r", ruleName = "n")
        val body = "payload".toRequestBody("text/plain".toMediaType())
        try {
            client.newCall(Request.Builder().url(server.url("/")).post(body).build()).execute()
            throw AssertionError("expected failure")
        } catch (_: IOException) {
        }
        assertEquals(0, server.requestCount)
        assertEquals(BodyCapture.Captured("payload", 7), host.only().requestBody)
    }

    @Test
    fun aMockedCallLogsABinaryRequestBodyToo() {
        host.mock = MockOutcome.Respond(code = 200, headers = emptyList(), bodyBase64 = "", delayMillis = 0, ruleId = "r", ruleName = "n")
        val bytes = byteArrayOf(0, 1, 2, -1)
        client.newCall(Request.Builder().url(server.url("/")).post(bytes.toRequestBody("application/octet-stream".toMediaType())).build()).execute().close()
        assertEquals(BodyCapture.Binary(4, base64Of(bytes)), host.only().requestBody)
    }

    @Test
    fun aMockedCallWithAStreamedBodyStillDoesNotTouchIt() {
        host.mock = MockOutcome.Respond(code = 200, headers = emptyList(), bodyBase64 = "", delayMillis = 0, ruleId = "r", ruleName = "n")
        var writes = 0
        val body = object : RequestBody() {
            override fun contentType() = "text/plain".toMediaType()
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) {
                writes++
            }
        }
        client.newCall(Request.Builder().url(server.url("/")).post(body).build()).execute().close()
        assertEquals(0, writes)
        assertEquals(BodyCapture.NotReadable("streamed body"), host.only().requestBody)
    }

    @Test
    fun aMockedCallReadsNoFurtherThanTheLimit() {
        host.mock = MockOutcome.Respond(code = 200, headers = emptyList(), bodyBase64 = "", delayMillis = 0, ruleId = "r", ruleName = "n")
        var written = 0L
        val body = object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun writeTo(sink: BufferedSink) {
                val chunk = ByteArray(64 * 1024)
                repeat(1_000) {
                    sink.write(chunk)
                    written += chunk.size
                }
            }
        }
        client.newCall(Request.Builder().url(server.url("/")).post(body).build()).execute().close()
        assertTrue(host.only().requestBody is BodyCapture.TooLarge)
        assertTrue("wrote $written", written < 4L * MAX_CAPTURED_BODY_BYTES)
    }

    @Test
    fun aReaderThatStopsAtTheEndOfTheJsonIsNotIncomplete() {
        val socket = ServerSocket(0)
        val serverThread = thread {
            socket.accept().use { conn ->
                conn.getInputStream().bufferedReader().readLine()
                val out = conn.getOutputStream()
                out.write(
                    ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nTransfer-Encoding: chunked\r\n\r\n" +
                        "b\r\n{\"ok\":true}\r\n0\r\n\r\n").toByteArray()
                )
                out.flush()
                Thread.sleep(300)
            }
        }
        client.newCall(Request.Builder().url("http://localhost:${socket.localPort}/").build()).execute().use { response ->
            val source = response.body.source()
            assertEquals("{\"ok\":true}", source.readUtf8(11))
        }
        serverThread.join(5_000)
        socket.close()

        assertEquals(BodyCapture.Captured("""{"ok":true}""", 11), host.only().responseBody)
    }

    private fun base64Of(bytes: ByteArray) = okio.Buffer().write(bytes).readByteString().base64()

    @Test
    fun aBinaryResponseAtTheLimitKeepsItsBase64() {
        val bytes = ByteArray(MAX_CAPTURED_BODY_BYTES.toInt()) { (it % 251).toByte() }
        server.enqueue(MockResponse.Builder().body(okio.Buffer().write(bytes)).addHeader("Content-Type", "application/octet-stream").build())
        val received = client.newCall(Request.Builder().url(server.url("/")).build()).execute().use { it.body.bytes() }
        assertArrayEquals(bytes, received)
        assertEquals(BodyCapture.Binary(bytes.size.toLong(), base64Of(bytes)), host.only().responseBody)
    }

    @Test
    fun aBinaryResponseOverTheLimitKeepsOnlyItsSize() {
        val bytes = ByteArray(MAX_CAPTURED_BODY_BYTES.toInt() + 1) { if (it % 100 == 0) 0 else 7 }
        server.enqueue(MockResponse.Builder().body(okio.Buffer().write(bytes)).addHeader("Content-Type", "application/octet-stream").build())
        val received = client.newCall(Request.Builder().url(server.url("/")).build()).execute().use { it.body.bytes() }
        assertEquals(bytes.size, received.size)
        assertEquals(BodyCapture.Binary(bytes.size.toLong(), null), host.only().responseBody)
    }

    @Test
    fun aBinaryRequestAtAndOverTheLimit() {
        server.enqueue(MockResponse.Builder().build())
        server.enqueue(MockResponse.Builder().build())
        val type = "application/octet-stream".toMediaType()
        val atLimit = ByteArray(MAX_CAPTURED_BODY_BYTES.toInt()) { if (it % 100 == 0) 0 else 9 }
        client.newCall(Request.Builder().url(server.url("/a")).post(atLimit.toRequestBody(type)).build()).execute().close()
        assertEquals(BodyCapture.Binary(atLimit.size.toLong(), base64Of(atLimit)), host.exchanges[0].requestBody)
        assertArrayEquals(atLimit, server.takeRequest().body!!.toByteArray())

        val over = ByteArray(atLimit.size + 1) { if (it % 100 == 0) 0 else 9 }
        client.newCall(Request.Builder().url(server.url("/b")).post(over.toRequestBody(type)).build()).execute().close()
        assertEquals(BodyCapture.Binary(over.size.toLong(), null), host.exchanges[1].requestBody)
        assertEquals(over.size, server.takeRequest().body!!.size.toInt())
    }

    private fun serve(contentType: String?, body: ByteArray, vararg headers: Pair<String, String>) {
        val builder = MockResponse.Builder().body(okio.Buffer().write(body))
        if (contentType != null) builder.addHeader("Content-Type", contentType)
        headers.forEach { (name, value) -> builder.addHeader(name, value) }
        server.enqueue(builder.build())
    }

    private fun readResponse() {
        client.newCall(Request.Builder().url(server.url("/")).header("Accept-Encoding", "gzip, deflate, br").build())
            .execute().use { it.body.bytes() }
    }

    private fun gzipped(text: String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(out).use { it.write(text.toByteArray()) }
        return out.toByteArray()
    }

    @Test
    fun jsonUnderAnUnlistedTypeNameIsText() {
        val json = """{"AuthenticationResult":{"AccessToken":"abc"}}"""
        serve("application/x-amz-json-1.1", json.toByteArray())
        readResponse()
        assertEquals(BodyCapture.Captured(json, json.length.toLong()), host.only().responseBody)
    }

    @Test
    fun jsonServedAsOctetStreamIsTextByItsBytes() {
        val json = """{"token":"abc"}"""
        serve("application/octet-stream", json.toByteArray())
        readResponse()
        assertEquals(BodyCapture.Captured(json, json.length.toLong()), host.only().responseBody)
    }

    @Test
    fun aBodyWithNoTypeIsTextByItsBytes() {
        serve(null, "plain words".toByteArray())
        readResponse()
        assertEquals(BodyCapture.Captured("plain words", 11), host.only().responseBody)
    }

    @Test
    fun aJwtTypeIsText() {
        val jwt = "eyJhbGciOiJIUzI1NiJ9.e30.sig"
        serve("application/jwt", jwt.toByteArray())
        readResponse()
        assertEquals(BodyCapture.Captured(jwt, jwt.length.toLong()), host.only().responseBody)
    }

    @Test
    fun pngBytesAreBinary() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13)
        serve("application/octet-stream", png)
        readResponse()
        assertEquals(BodyCapture.Binary(png.size.toLong(), base64Of(png)), host.only().responseBody)
    }

    @Test
    fun aNulByteMakesTextBinary() {
        val bytes = "ok\u0000ok".toByteArray()
        serve("application/octet-stream", bytes)
        readResponse()
        assertEquals(BodyCapture.Binary(bytes.size.toLong(), base64Of(bytes)), host.only().responseBody)
    }

    @Test
    fun aMultiByteCharacterCutByTheSniffWindowStillCountsAsText() {
        // 'é' is two bytes and its first byte is the last one in the 8 KiB window.
        val text = "a".repeat(SNIFF_BYTES - 1) + "é" + "b".repeat(100)
        serve("application/octet-stream", text.toByteArray())
        readResponse()
        assertEquals(BodyCapture.Captured(text, text.toByteArray().size.toLong()), host.only().responseBody)
    }

    @Test
    fun aGzippedBodyIsDecodedBeforeItIsCaptured() {
        val json = """{"access_token":"abc"}"""
        serve("application/json", gzipped(json), "Content-Encoding" to "gzip")
        readResponse()
        assertEquals(BodyCapture.Captured(json, json.length.toLong()), host.only().responseBody)
    }

    @Test
    fun aGzippedBodyOfAnUnlistedTypeIsDecodedAndSniffed() {
        val json = """{"access_token":"abc"}"""
        serve("application/octet-stream", gzipped(json), "Content-Encoding" to "gzip")
        readResponse()
        assertEquals(BodyCapture.Captured(json, json.length.toLong()), host.only().responseBody)
    }

    @Test
    fun aDeflatedBodyIsDecoded() {
        val json = """{"a":1}"""
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.DeflaterOutputStream(out).use { it.write(json.toByteArray()) }
        serve("application/json", out.toByteArray(), "Content-Encoding" to "deflate")
        readResponse()
        assertEquals(BodyCapture.Captured(json, json.length.toLong()), host.only().responseBody)
    }

    @Test
    fun aBodyInAnotherEncodingIsBinaryWithTheReason() {
        val bytes = byteArrayOf(0x1b, 0x2a, 0x00, 0x7f)
        serve("application/json", bytes, "Content-Encoding" to "br")
        readResponse()
        assertEquals(BodyCapture.Binary(bytes.size.toLong(), base64Of(bytes), "encoded: br"), host.only().responseBody)
    }

    @Test
    fun aBodyThatClaimsGzipButIsNotIsBinaryWithTheReason() {
        serve("application/json", "not gzip".toByteArray(), "Content-Encoding" to "gzip")
        readResponse()
        val body = host.only().responseBody as BodyCapture.Binary
        assertEquals("encoded: gzip", body.reason)
    }

    @Test
    fun aGzippedBodyThatInflatesPastTheLimitIsTruncatedText() {
        val text = "x".repeat(MAX_CAPTURED_BODY_BYTES.toInt() + 5_000)
        serve("text/plain", gzipped(text), "Content-Encoding" to "gzip")
        readResponse()
        val body = host.only().responseBody as BodyCapture.Truncated
        assertEquals(MAX_CAPTURED_BODY_BYTES.toInt(), body.content.length)
        assertTrue(body.byteCount > MAX_CAPTURED_BODY_BYTES)
    }

    @Test
    fun aGzippedRequestBodyIsDecodedToo() {
        server.enqueue(MockResponse.Builder().build())
        val json = """{"password":"p"}"""
        val body = gzipped(json).toRequestBody("application/octet-stream".toMediaType())
        client.newCall(Request.Builder().url(server.url("/")).header("Content-Encoding", "gzip").post(body).build()).execute().close()
        assertEquals(BodyCapture.Captured(json, json.length.toLong()), host.only().requestBody)
    }

    @Test
    fun jsonRequestUnderAnUnlistedTypeIsText() {
        server.enqueue(MockResponse.Builder().build())
        val body = """{"a":1}""".toRequestBody("application/x-amz-json-1.1".toMediaType())
        client.newCall(Request.Builder().url(server.url("/")).post(body).build()).execute().close()
        assertEquals(BodyCapture.Captured("""{"a":1}""", 7), host.only().requestBody)
    }

    @Test
    fun aMockedJsonBodyUnderAnUnlistedTypeIsText() {
        host.mock = MockOutcome.Respond(
            200, listOf("Content-Type" to "application/octet-stream"), okio.Buffer().writeUtf8("""{"a":1}""").readByteString().base64(), 0,
            ruleId = "r", ruleName = "n",
        )
        client.newCall(Request.Builder().url(server.url("/")).build()).execute().use { it.body.bytes() }
        assertEquals(BodyCapture.Captured("""{"a":1}""", 7), host.only().responseBody)
    }

    private fun get(path: String = "/") = client.newCall(Request.Builder().url(server.url(path)).build())

    @Test
    fun mockRecordsCarryRuleIdNameActionAndDelay() {
        host.mock = MockOutcome.Respond(200, emptyList(), "", delayMillis = 20, ruleId = "r-1", ruleName = "Respond rule")
        get().execute().close()
        assertEquals(HttpExchange.MockRecord("r-1", "Respond rule", MockAction.RESPOND, 20), host.exchanges[0].mock)

        host.mock = MockOutcome.Fail(FailKind.TIMEOUT, null, delayMillis = 0, ruleId = "r-2", ruleName = "Fail rule")
        try { get().execute().close() } catch (_: IOException) { }
        assertEquals(HttpExchange.MockRecord("r-2", "Fail rule", MockAction.FAIL, 0), host.exchanges[1].mock)
        assertEquals(HttpExchange.State.FAILED, host.exchanges[1].state)

        server.enqueue(MockResponse.Builder().body("real").build())
        host.mock = MockOutcome.Passthrough(delayMillis = 5, ruleId = "r-3", ruleName = "Pass rule")
        get().execute().use { it.body.string() }
        assertEquals(HttpExchange.MockRecord("r-3", "Pass rule", MockAction.PASSTHROUGH, 5), host.exchanges[2].mock)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun anUnmockedCallHasNoMockRecord() {
        server.enqueue(MockResponse.Builder().body("real").build())
        get().execute().use { it.body.string() }
        assertEquals(null, host.only().mock)
    }

    @Test
    fun anAuthRetryIsAHopBeforeTheRetriedCall() {
        server.enqueue(MockResponse.Builder().code(401).addHeader("WWW-Authenticate", "Basic realm=\"t\"").build())
        server.enqueue(MockResponse.Builder().body("ok").build())
        val authed = client.newBuilder()
            .authenticator { _, response -> response.request.newBuilder().header("Authorization", "Basic dTpw").build() }
            .build()
        val text = authed.newCall(Request.Builder().url(server.url("/secret")).build()).execute().use { it.body.string() }
        assertEquals("ok", text)

        val (hop, final) = host.exchanges
        assertEquals(listOf(true, false), host.exchanges.map { it.redirectHop })
        assertEquals(listOf(401, 200), host.exchanges.map { it.responseCode })
        assertEquals(null, hop.requestHeaders.firstOrNull { it.first == "Authorization" })
        assertEquals("Basic dTpw", final.requestHeaders.first { it.first == "Authorization" }.second)
    }

    @Test
    fun aRedirectChainIsARowPerHopAndTheFinalCall() {
        server.enqueue(MockResponse.Builder().code(301).addHeader("Location", "/final").addHeader("Set-Cookie", "a=1").build())
        server.enqueue(MockResponse.Builder().body("done").build())
        host.mock = MockOutcome.Passthrough(0, ruleId = "r-9", ruleName = "Watch")
        val text = get("/start").execute().use { it.body.string() }
        assertEquals("done", text)

        assertEquals(2, host.exchanges.size)
        val (hop, final) = host.exchanges
        assertTrue(hop.redirectHop)
        assertFalse(final.redirectHop)
        assertEquals(301, hop.responseCode)
        assertEquals(HttpExchange.State.COMPLETED, hop.state)
        assertEquals(server.url("/start").toString(), hop.url)
        assertEquals("/final", hop.responseHeader("Location"))
        assertEquals(BodyCapture.NotReadable("dropped by OkHttp"), hop.responseBody)
        assertEquals("r-9", hop.mock?.ruleId)

        assertEquals(null, final.mock)
        assertEquals(200, final.responseCode)
        assertEquals(server.url("/final").toString(), final.url)
        assertEquals(BodyCapture.Captured("done", 4), final.responseBody)
        assertTrue(hop.id < final.id)
        assertTrue(hop.startedAtMillis <= final.startedAtMillis)
        assertTrue(hop.durationMillis <= final.startedAtMillis - hop.startedAtMillis + 1)
    }

    @Test
    fun aTwoStepRedirectChainIsRecordedOldestFirst() {
        server.enqueue(MockResponse.Builder().code(302).addHeader("Location", "/b").build())
        server.enqueue(MockResponse.Builder().code(307).addHeader("Location", "/c").build())
        server.enqueue(MockResponse.Builder().body("c").build())
        get("/a").execute().use { it.body.string() }
        assertEquals(listOf("/a", "/b", "/c"), host.exchanges.map { it.path })
        assertEquals(listOf(true, true, false), host.exchanges.map { it.redirectHop })
        assertEquals(host.exchanges.map { it.id }, host.exchanges.map { it.id }.sorted())
    }

    @Test
    fun aMockRuleIsMatchedOnlyAgainstTheRequestTheAppMade() {
        server.enqueue(MockResponse.Builder().code(302).addHeader("Location", "/b").build())
        server.enqueue(MockResponse.Builder().code(302).addHeader("Location", "/c").build())
        server.enqueue(MockResponse.Builder().body("c").build())
        get("/a").execute().use { it.body.string() }
        assertEquals(listOf(server.url("/a").toString()), host.askedUrls)
        assertEquals(3, server.requestCount)
    }

    @Test
    fun aMocked3xxIsTheAppsResponseAndIsNotFollowed() {
        host.mock = MockOutcome.Respond(302, listOf("Location" to "/b"), "", delayMillis = 0, ruleId = "r", ruleName = "n")
        get("/a").execute().use { assertEquals(302, it.code) }
        assertEquals(0, server.requestCount)
        assertFalse(host.only().redirectHop)
        assertEquals("r", host.only().mock?.ruleId)
    }

    @Test
    fun aChainThatEndsInAnErrorKeepsItsHopsAndFailsTheLastRequest() {
        val closedPort = ServerSocket(0).use { it.localPort }
        val gone = "http://127.0.0.1:$closedPort/gone"
        server.enqueue(MockResponse.Builder().code(302).addHeader("Location", gone).build())
        host.mock = MockOutcome.Passthrough(0, ruleId = "r-1", ruleName = "Watch")
        try {
            get("/start").execute().close()
        } catch (_: IOException) {
        }

        assertEquals(2, host.exchanges.size)
        val (hop, failed) = host.exchanges
        assertTrue(hop.redirectHop)
        assertEquals(302, hop.responseCode)
        assertEquals(server.url("/start").toString(), hop.url)
        assertEquals("r-1", hop.mock?.ruleId)
        assertFalse(failed.redirectHop)
        assertEquals(HttpExchange.State.FAILED, failed.state)
        assertEquals(gone, failed.url)
        assertEquals(null, failed.mock)
        assertTrue(failed.error.orEmpty().startsWith("ConnectException"))
        assertTrue(hop.startedAtMillis + hop.durationMillis <= failed.startedAtMillis)
    }

    @Test
    fun aCallWithoutRedirectsHasNoHops() {
        server.enqueue(MockResponse.Builder().body("x").build())
        get().execute().use { it.body.string() }
        assertFalse(host.only().redirectHop)
    }

    @Test
    fun aCallIsInFlightFromTheHeadersUntilTheBodyEnds() {
        server.enqueue(MockResponse.Builder().body("hello").build())
        val response = get().execute()
        assertEquals(HttpExchange.State.IN_FLIGHT, host.only().state)
        assertEquals(BodyCapture.Pending, host.only().responseBody)
        response.body.string()
        assertEquals(HttpExchange.State.COMPLETED, host.only().state)
        response.close()
    }

    @Test
    fun aBodyClosedUnreadEndsCompletedButIncomplete() {
        server.enqueue(MockResponse.Builder().body("x".repeat(100_000)).build())
        get().execute().close()
        assertEquals(HttpExchange.State.COMPLETED, host.only().state)
    }

    @Test
    fun aMockedResponseAndAServerErrorAreCompleted() {
        host.mock = MockOutcome.Respond(500, emptyList(), "", delayMillis = 0, ruleId = "r", ruleName = "n")
        get().execute().close()
        assertEquals(HttpExchange.State.COMPLETED, host.only().state)
    }

    @Test
    fun aCallThatThrowsIsFailed() {
        server.close()
        try { get().execute().close() } catch (_: IOException) { }
        assertEquals(HttpExchange.State.FAILED, host.only().state)
    }
}
