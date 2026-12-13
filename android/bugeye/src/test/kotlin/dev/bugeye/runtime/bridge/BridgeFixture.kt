package dev.bugeye.runtime.bridge

import dev.bugeye.runtime.crashes.CrashLog
import dev.bugeye.runtime.events.EventLog
import dev.bugeye.runtime.export.SessionManifest
import dev.bugeye.runtime.export.SessionSnapshot
import dev.bugeye.runtime.flags.FlagBoard
import dev.bugeye.runtime.mocking.MockBook
import dev.bugeye.runtime.network.TrafficLog
import dev.bugeye.runtime.persist.StorageDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.Socket
import org.json.JSONArray
import org.json.JSONObject

internal class Reply(val status: Int, val headers: Map<String, String>, val body: ByteArray) {
    val text: String get() = String(body, Charsets.UTF_8)

    fun json(): JSONObject = JSONObject(text)

    fun items(): JSONArray = json().getJSONArray("items")

    fun errorCode(): String = json().getJSONObject("error").getString("code")
}

/** One raw HTTP exchange: sends [raw] as written and reads until the server closes. */
internal fun rawExchange(port: Int, raw: ByteArray, readTimeoutMs: Int = 5_000): Reply? {
    Socket(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), port).use { socket ->
        socket.soTimeout = readTimeoutMs
        socket.getOutputStream().apply {
            write(raw)
            flush()
        }
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = try {
                socket.getInputStream().read(buffer)
            } catch (_: java.net.SocketException) {
                -1
            }
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return parseReply(out.toByteArray())
    }
}

internal fun parseReply(bytes: ByteArray): Reply? {
    if (bytes.isEmpty()) return null
    val text = String(bytes, Charsets.ISO_8859_1)
    val split = text.indexOf("\r\n\r\n")
    val head = text.substring(0, split).split("\r\n")
    val status = head[0].split(' ')[1].toInt()
    val headers = head.drop(1).associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
    return Reply(status, headers, bytes.copyOfRange(split + 4, bytes.size))
}

internal class BridgeFixture(root: File, clock: () -> Long = System::currentTimeMillis) {
    val directory = File(root, "bugeye").apply { mkdirs() }
    private fun dir(name: String) = StorageDir { File(directory, name).apply { mkdirs() } }

    val traffic = TrafficLog()
    val events = EventLog()
    val crashes = CrashLog(dir("crashes"))
    val flags = FlagBoard(dir("flags"), runOnMain = Runnable::run)
    val mocks = MockBook(dir("mocks"))
    val token = BridgeToken(File(directory, BridgeToken.FILE_NAME))
    val clients = BridgeClients(clock)

    @Volatile var on = true

    val sources = BridgeSources(
        traffic,
        events,
        crashes,
        flags,
        mocks,
        identity = { BridgeIdentity("android", "dev.example", "1.2.3", "0.1.0", "Pixel Test") },
        snapshot = {
            SessionSnapshot(
                exchanges = traffic.exchanges.value,
                events = events.events.value,
                crashLines = crashes.storedLines(),
                flagOverrides = flags.overrides.value,
                mockRules = mocks.rules.value,
            )
        },
        app = { SessionManifest.App("dev.example", "Example", "1.2.3", "7") },
        device = { SessionManifest.Device("14", "Pixel Test") },
        exportDir = { File(root, "exports") },
    )
    val prompts = mutableListOf<String>()
    val approval = BridgeApproval(clock, onPrompt = { prompts += it })
    val audit = BridgeAudit(File(directory, "bridge-audit.json"), clock)
    val service = BridgeService(sources, token, clients, approval, audit, isOn = { on })
    val server = BridgeServer(service::handle, ports = 0..0)
    val port: Int = server.start()!!

    val goodToken: String get() = token.current()

    fun call(
        method: String,
        path: String,
        body: String? = null,
        bearer: String? = goodToken,
        headers: Map<String, String> = emptyMap(),
    ): Reply {
        val payload = body?.toByteArray(Charsets.UTF_8)
        val head = StringBuilder("$method $path HTTP/1.1\r\nHost: 127.0.0.1\r\n")
        if (bearer != null) head.append("Authorization: Bearer $bearer\r\n")
        headers.forEach { (k, v) -> head.append("$k: $v\r\n") }
        if (payload != null) head.append("Content-Length: ${payload.size}\r\n")
        head.append("\r\n")
        val raw = head.toString().toByteArray(Charsets.ISO_8859_1) + (payload ?: ByteArray(0))
        return rawExchange(port, raw)!!
    }

    fun get(path: String, bearer: String? = goodToken, headers: Map<String, String> = emptyMap()) =
        call("GET", path, null, bearer, headers)

    private val exports = File(root, "exports")

    fun exportFolder(): File = exports.also { it.mkdirs() }

    /** What the person does at the device: accept the prompt the first write raised. */
    fun approveWrites() {
        approval.check("test")
        approval.approve()
    }

    fun close() = server.stop()
}
