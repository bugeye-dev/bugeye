package dev.bugeye.runtime.bridge

import dev.bugeye.runtime.persist.BugeyeStorage
import dev.bugeye.runtime.persist.SpecJson
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.BindException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

/** Header names are lower case. [path] is split into decoded segments. */
internal class BridgeRequest(
    val method: String,
    val segments: List<String>,
    val query: Map<String, String>,
    val headers: Map<String, String>,
    val body: ByteArray = ByteArray(0),
) {
    fun header(name: String): String? = headers[name.lowercase()]
}

/** Either [body] or [file] is the payload. A [file] is streamed, then [cleanup] runs. */
internal class BridgeResponse(
    val status: Int,
    val contentType: String = JSON_TYPE,
    val body: ByteArray = ByteArray(0),
    val file: File? = null,
    val headers: Map<String, String> = emptyMap(),
    val cleanup: () -> Unit = {},
) {
    companion object {
        const val JSON_TYPE = "application/json; charset=utf-8"

        fun json(status: Int, value: JSONObject) = BridgeResponse(status, body = SpecJson.text(value).toByteArray())

        fun json(status: Int, value: JSONArray) = BridgeResponse(status, body = SpecJson.text(value).toByteArray())

        fun error(status: Int, code: String, message: String, headers: Map<String, String> = emptyMap()) =
            BridgeResponse(
                status,
                body = SpecJson.text(
                    JSONObject().put("error", JSONObject().put("code", code).put("message", message)),
                ).toByteArray(),
                headers = headers,
            )
    }
}

internal data class BridgeLimits(
    val maxHeadBytes: Int = 16 * 1024,
    val maxHeaders: Int = 64,
    val maxBodyBytes: Int = 64 * 1024,
    /** Longest wait for one read. */
    val readTimeoutMs: Int = 3_000,
    /** From the first byte to the last of one request. */
    val requestTimeoutMs: Long = 10_000,
    val workers: Int = 4,
    val queued: Int = 8,
)

/** A request the server turned away before the handler saw it. */
internal class BadRequest(val status: Int, reason: String) : Exception(reason)

/**
 * A small HTTP/1.1 server on loopback: one request per connection, a fixed pool, hard size and time limits.
 * Everything is read with a deadline, so a slow or stuck client holds a worker for at most the request timeout.
 */
internal class BridgeServer(
    private val handler: (BridgeRequest) -> BridgeResponse,
    private val limits: BridgeLimits = BridgeLimits(),
    private val ports: IntRange = DEFAULT_PORTS,
    private val address: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)),
    private val clock: () -> Long = System::nanoTime,
) {
    @Volatile private var socket: ServerSocket? = null

    @Volatile private var pool: ThreadPoolExecutor? = null

    val port: Int? get() = socket?.localPort

    val host: InetAddress get() = address

    /** Binds the first free port in the range and returns it, or null when all are taken. */
    @Synchronized
    fun start(): Int? {
        socket?.let { return it.localPort }
        val bound = ports.firstNotNullOfOrNull { candidate ->
            try {
                ServerSocket(candidate, BACKLOG, address)
            } catch (_: BindException) {
                null
            } catch (_: IOException) {
                null
            }
        } ?: return null
        val workers = ThreadPoolExecutor(
            limits.workers,
            limits.workers,
            0,
            TimeUnit.MILLISECONDS,
            ArrayBlockingQueue(limits.queued),
            { runnable -> Thread(runnable, "bugeye-bridge").apply { isDaemon = true } },
            ThreadPoolExecutor.AbortPolicy(),
        )
        socket = bound
        pool = workers
        Thread({ acceptLoop(bound, workers) }, "bugeye-bridge-accept").apply { isDaemon = true }.start()
        return bound.localPort
    }

    @Synchronized
    fun stop() {
        socket?.let { runCatching { it.close() } }
        pool?.shutdownNow()
        socket = null
        pool = null
    }

    private fun acceptLoop(server: ServerSocket, workers: ThreadPoolExecutor) {
        while (!server.isClosed) {
            val client = try {
                server.accept()
            } catch (_: IOException) {
                return
            }
            try {
                workers.execute { serve(client) }
            } catch (_: RejectedExecutionException) {
                runCatching { client.close() }
            }
        }
    }

    private fun serve(client: Socket) {
        client.use { connection ->
            try {
                connection.soTimeout = limits.readTimeoutMs
                connection.tcpNoDelay = true
                val reply = try {
                    handler(read(connection.getInputStream().buffered()))
                } catch (bad: BadRequest) {
                    BridgeResponse.error(bad.status, "bad_request", bad.message ?: "bad request")
                } catch (_: SocketTimeoutException) {
                    return
                }
                write(connection, reply)
            } catch (_: IOException) {
                // The client went away; nothing to tell it.
            } catch (error: Throwable) {
                BugeyeStorage.warn("bridge request failed: $error")
                runCatching {
                    write(connection, BridgeResponse.error(500, "internal_error", "The bridge failed on this request."))
                }
            }
        }
    }

    private fun read(input: InputStream): BridgeRequest {
        val deadline = clock() + limits.requestTimeoutMs * 1_000_000
        val head = readHead(input, deadline)
        val lines = head.split("\r\n")
        val parts = lines[0].split(' ')
        if (parts.size != 3 || parts[2] != "HTTP/1.1") throw BadRequest(400, "Malformed request line.")
        val method = parts[0]
        if (method.isEmpty() || method.any { it !in 'A'..'Z' }) throw BadRequest(400, "Malformed method.")
        val headers = HashMap<String, String>()
        if (lines.size - 1 > limits.maxHeaders) throw BadRequest(431, "Too many headers.")
        for (line in lines.drop(1)) {
            val colon = line.indexOf(':')
            if (colon <= 0 || line[0] == ' ' || line[0] == '\t') throw BadRequest(400, "Malformed header.")
            val name = line.substring(0, colon).lowercase()
            if (name.any { it <= ' ' || it == '\u007f' }) throw BadRequest(400, "Malformed header name.")
            val value = line.substring(colon + 1).trim()
            if (name in SINGLE_VALUED && name in headers) throw BadRequest(400, "Repeated $name header.")
            headers[name] = value
        }
        if ("transfer-encoding" in headers) throw BadRequest(501, "Chunked bodies are not supported.")
        val length = headers["content-length"]?.let {
            it.toIntOrNull()?.takeIf { n -> n >= 0 && it.all(Char::isDigit) } ?: throw BadRequest(400, "Bad length.")
        } ?: 0
        if (length > limits.maxBodyBytes) throw BadRequest(413, "The body is over ${limits.maxBodyBytes} bytes.")
        val body = readExactly(input, length, deadline)
        val (segments, query) = split(parts[1])
        return BridgeRequest(method, segments, query, headers, body)
    }

    private fun readHead(input: InputStream, deadline: Long): String {
        val out = ByteArrayOutputStream(512)
        var matched = 0
        while (matched < 4) {
            if (clock() > deadline) throw SocketTimeoutException("request took too long")
            val next = input.read()
            if (next < 0) throw if (out.size() == 0) SocketTimeoutException("closed") else BadRequest(400, "Cut short.")
            if (out.size() >= limits.maxHeadBytes) throw BadRequest(431, "The headers are too large.")
            out.write(next)
            matched = if (next == TERMINATOR[matched].code) {
                matched + 1
            } else if (next == '\r'.code) {
                1
            } else {
                0
            }
        }
        val text = String(out.toByteArray(), 0, out.size() - 4, Charsets.ISO_8859_1)
        if (text.any { it == '\u0000' } || text.replace("\r\n", "").any { it == '\r' || it == '\n' }) {
            throw BadRequest(400, "Bare line break in the headers.")
        }
        return text
    }

    private fun readExactly(input: InputStream, length: Int, deadline: Long): ByteArray {
        val buffer = ByteArray(length)
        var done = 0
        while (done < length) {
            if (clock() > deadline) throw SocketTimeoutException("request took too long")
            val got = input.read(buffer, done, length - done)
            if (got < 0) throw BadRequest(400, "The body ended early.")
            done += got
        }
        return buffer
    }

    private fun split(target: String): Pair<List<String>, Map<String, String>> {
        if (!target.startsWith("/")) throw BadRequest(400, "The target must be a path.")
        val queryAt = target.indexOf('?')
        val path = if (queryAt < 0) target else target.substring(0, queryAt)
        val rawQuery = if (queryAt < 0) "" else target.substring(queryAt + 1)
        try {
            val segments = path.split('/').drop(1).map { URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }
            val query = LinkedHashMap<String, String>()
            for (pair in rawQuery.split('&').filter { it.isNotEmpty() }) {
                val eq = pair.indexOf('=')
                val name = URLDecoder.decode(if (eq < 0) pair else pair.substring(0, eq), "UTF-8")
                val value = if (eq < 0) "" else URLDecoder.decode(pair.substring(eq + 1), "UTF-8")
                if (name !in query) query[name] = value
            }
            return segments to query
        } catch (_: IllegalArgumentException) {
            throw BadRequest(400, "Bad percent-encoding.")
        }
    }

    private fun write(connection: Socket, reply: BridgeResponse) {
        try {
            val length = reply.file?.length() ?: reply.body.size.toLong()
            val head = StringBuilder()
                .append("HTTP/1.1 ").append(reply.status).append(' ').append(reasonOf(reply.status)).append("\r\n")
                .append("Content-Type: ").append(reply.contentType).append("\r\n")
                .append("Content-Length: ").append(length).append("\r\n")
                .append("Cache-Control: no-store\r\n")
                .append("X-Content-Type-Options: nosniff\r\n")
                .append("Connection: close\r\n")
            reply.headers.forEach { (name, value) -> head.append(name).append(": ").append(value).append("\r\n") }
            head.append("\r\n")
            val out = connection.getOutputStream().buffered()
            out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
            if (reply.file != null) reply.file.inputStream().use { it.copyTo(out) } else out.write(reply.body)
            out.flush()
        } finally {
            reply.cleanup()
        }
    }

    companion object {
        val DEFAULT_PORTS = 47831..47840
        private const val BACKLOG = 16
        private const val TERMINATOR = "\r\n\r\n"
        private val SINGLE_VALUED = setOf("content-length", "authorization", "host", "x-bugeye-client")

        fun reasonOf(status: Int): String = when (status) {
            200 -> "OK"
            201 -> "Created"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            413 -> "Payload Too Large"
            429 -> "Too Many Requests"
            431 -> "Request Header Fields Too Large"
            501 -> "Not Implemented"
            503 -> "Service Unavailable"
            else -> "Error"
        }
    }
}
