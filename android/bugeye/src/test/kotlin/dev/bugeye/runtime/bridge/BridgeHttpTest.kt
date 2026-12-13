package dev.bugeye.runtime.bridge

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeHttpTest {

    private val servers = mutableListOf<BridgeServer>()

    @After
    fun stop() = servers.forEach { it.stop() }

    private fun server(
        limits: BridgeLimits = BridgeLimits(),
        ports: IntRange = 0..0,
        handler: (BridgeRequest) -> BridgeResponse = { BridgeResponse.json(200, JSONObject().put("ok", true)) },
    ) = BridgeServer(handler, limits, ports).also { servers += it }

    private fun send(port: Int, text: String) = rawExchange(port, text.toByteArray(Charsets.ISO_8859_1))

    @Test
    fun listensOnLoopbackOnly() {
        val bridge = server()
        bridge.start()
        assertTrue(bridge.host.isLoopbackAddress)
    }

    @Test
    fun takesTheFirstFreePortInTheRange() {
        val first = ServerSocket(0, 1, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
        first.use {
            val base = first.localPort
            val bridge = server(ports = base..base + 3)
            val port = bridge.start()
            assertNotNull(port)
            assertTrue(port!! in base + 1..base + 3)
        }
    }

    @Test
    fun givesUpWhenEveryPortIsTaken() {
        val busy = ServerSocket(0, 1, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
        busy.use { assertNull(server(ports = busy.localPort..busy.localPort).start()) }
    }

    @Test
    fun decodesThePathAndTheQuery() {
        var seen: BridgeRequest? = null
        val bridge = server { request ->
            seen = request
            BridgeResponse.json(200, JSONObject())
        }
        val port = bridge.start()!!
        send(port, "GET /v1/flags/new%2Fkey%20x+y?q=a%20b+c&limit=5 HTTP/1.1\r\nHost: x\r\nX-Thing:  padded \r\n\r\n")
        assertEquals(listOf("v1", "flags", "new/key x+y"), seen!!.segments)
        assertEquals("a b c", seen!!.query["q"])
        assertEquals("5", seen!!.query["limit"])
        assertEquals("padded", seen!!.header("x-thing"))
    }

    @Test
    fun readsABodyByItsLength() {
        var body = ""
        val port = server { request ->
            body = String(request.body, Charsets.UTF_8)
            BridgeResponse.json(200, JSONObject())
        }.start()!!
        send(port, "POST /v1/x HTTP/1.1\r\nContent-Length: 9\r\n\r\n{\"a\":\"b\"}")
        assertEquals("{\"a\":\"b\"}", body)
    }

    @Test
    fun answersAnErrorForMalformedRequests() {
        val port = server().start()!!
        assertEquals(400, send(port, "GARBAGE\r\n\r\n")!!.status)
        assertEquals(400, send(port, "GET /v1/info HTTP/1.0\r\n\r\n")!!.status)
        assertEquals(400, send(port, "GET http://x/v1/info HTTP/1.1\r\n\r\n")!!.status)
        assertEquals(400, send(port, "GET /v1/info HTTP/1.1\r\nbad header\r\n\r\n")!!.status)
        assertEquals(400, send(port, "GET /v1/info HTTP/1.1\r\nA: 1\r\n folded\r\n\r\n")!!.status)
        assertEquals(400, send(port, "GET /v1/%zz HTTP/1.1\r\n\r\n")!!.status)
        assertEquals(
            400,
            send(port, "GET /v1/info HTTP/1.1\r\nContent-Length: 1\r\nContent-Length: 1\r\n\r\nx")!!.status,
        )
        assertEquals(400, send(port, "GET /v1/info HTTP/1.1\r\nContent-Length: -1\r\n\r\n")!!.status)
        assertEquals("bad_request", send(port, "GARBAGE\r\n\r\n")!!.errorCode())
    }

    @Test
    fun refusesChunkedBodies() {
        val port = server().start()!!
        assertEquals(501, send(port, "POST /v1/x HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n0\r\n\r\n")!!.status)
    }

    @Test
    fun refusesAnOversizeBodyBeforeReadingIt() {
        val port = server(BridgeLimits(maxBodyBytes = 100)).start()!!
        val reply = send(port, "POST /v1/x HTTP/1.1\r\nContent-Length: 101\r\n\r\n")
        assertEquals(413, reply!!.status)
    }

    @Test
    fun refusesOversizeAndOverlongHeaders() {
        val port = server(BridgeLimits(maxHeadBytes = 256, maxHeaders = 3)).start()!!
        assertEquals(431, send(port, "GET /" + "a".repeat(300) + " HTTP/1.1\r\n\r\n")!!.status)
        assertEquals(431, send(port, "GET / HTTP/1.1\r\nA: 1\r\nB: 2\r\nC: 3\r\nD: 4\r\n\r\n")!!.status)
    }

    @Test
    fun dropsAClientThatSendsTooSlowly() {
        val port = server(BridgeLimits(readTimeoutMs = 100, requestTimeoutMs = 400)).start()!!
        val started = System.nanoTime()
        Socket(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), port).use { socket ->
            socket.soTimeout = 5_000
            val out = socket.getOutputStream()
            out.write("GET / HTTP/1.1\r\n".toByteArray())
            out.flush()
            // Never finishes the head: the server must give up on its own.
            assertEquals(-1, socket.getInputStream().read())
        }
        assertTrue("took ${(System.nanoTime() - started) / 1_000_000} ms", System.nanoTime() - started < 3_000_000_000)
        assertEquals(200, send(port, "GET /v1/info HTTP/1.1\r\n\r\n")!!.status)
    }

    @Test
    fun aClientDrippingBytesIsCutAtTheDeadline() {
        val port = server(BridgeLimits(readTimeoutMs = 200, requestTimeoutMs = 500)).start()!!
        val started = System.nanoTime()
        Socket(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), port).use { socket ->
            socket.soTimeout = 5_000
            val out = socket.getOutputStream()
            var closed = false
            for (i in 0 until 40) {
                try {
                    out.write('G'.code)
                    out.flush()
                    Thread.sleep(100)
                } catch (_: java.io.IOException) {
                    closed = true
                    break
                }
                if (socket.getInputStream().available() > 0) break
            }
            val end = try {
                socket.getInputStream().read()
            } catch (_: java.io.IOException) {
                -1
            }
            assertTrue(closed || end == -1)
        }
        assertTrue(System.nanoTime() - started < 4_000_000_000)
    }

    @Test
    fun turnsAwayConnectionsBeyondThePool() {
        val gate = java.util.concurrent.CountDownLatch(1)
        val bridge = server(BridgeLimits(workers = 1, queued = 1)) {
            gate.await(10, java.util.concurrent.TimeUnit.SECONDS)
            BridgeResponse.json(200, JSONObject())
        }
        val port = bridge.start()!!
        val address = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val sockets = (1..3).map {
            Socket(address, port).also { s ->
                s.getOutputStream().write("GET / HTTP/1.1\r\n\r\n".toByteArray())
                s.getOutputStream().flush()
                Thread.sleep(150)
            }
        }
        try {
            // The third found the worker busy and the queue full, so it was closed unanswered.
            sockets[2].soTimeout = 3_000
            val end = try {
                sockets[2].getInputStream().read()
            } catch (_: java.net.SocketException) {
                -1
            }
            assertEquals(-1, end)
        } finally {
            gate.countDown()
            sockets.forEach { it.close() }
        }
    }

    @Test
    fun aFailingHandlerGivesA500AndTheServerCarriesOn() {
        var fail = true
        val port = server {
            if (fail) throw IllegalStateException("boom")
            BridgeResponse.json(200, JSONObject())
        }.start()!!
        val failed = send(port, "GET / HTTP/1.1\r\n\r\n")!!
        assertEquals(500, failed.status)
        assertTrue(failed.text.contains("internal_error"))
        fail = false
        assertEquals(200, send(port, "GET / HTTP/1.1\r\n\r\n")!!.status)
    }

    @Test
    fun repliesCarryNoCorsAndAreNeverCached() {
        val port = server().start()!!
        val reply = send(port, "GET / HTTP/1.1\r\n\r\n")!!
        assertEquals("no-store", reply.headers["cache-control"])
        assertEquals("nosniff", reply.headers["x-content-type-options"])
        assertEquals("close", reply.headers["connection"])
        assertTrue(reply.headers.keys.none { it.startsWith("access-control-") })
    }

    @Test
    fun streamsAFileAndThenCleansUp() {
        val file = java.io.File.createTempFile("bridge", ".zip").apply {
            writeBytes(ByteArray(100_000) { it.toByte() })
        }
        var cleaned = false
        val port = server {
            BridgeResponse(200, "application/zip", file = file, cleanup = { cleaned = true })
        }.start()!!
        val reply = send(port, "GET / HTTP/1.1\r\n\r\n")!!
        assertEquals(100_000, reply.body.size)
        assertEquals("application/zip", reply.headers["content-type"])
        assertTrue(cleaned)
        file.delete()
    }
}
