package dev.bugeye.runtime.bridge

import dev.bugeye.runtime.crashes.CrashLog
import dev.bugeye.runtime.events.EventLog
import dev.bugeye.runtime.export.SessionManifest
import dev.bugeye.runtime.export.SessionSnapshot
import dev.bugeye.runtime.flags.FlagBoard
import dev.bugeye.runtime.mocking.MockBook
import dev.bugeye.runtime.network.TrafficLog
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** What `GET /v1/info` says about the app. */
internal data class BridgeIdentity(val platform: String, val bugeyeVersion: String)

/** The stores the bridge reads and changes. They are the app's own, never copies. */
internal class BridgeSources(
    val traffic: TrafficLog,
    val events: EventLog,
    val crashes: CrashLog,
    val flags: FlagBoard,
    val mocks: MockBook,
    val identity: () -> BridgeIdentity,
    /** For the session bundle: the same snapshot the Share screen takes. */
    val snapshot: () -> SessionSnapshot,
    val app: () -> SessionManifest.App,
    val device: () -> SessionManifest.Device,
    /** Where session files are built, until they are sent. */
    val exportDir: () -> File,
)

/** Checks who is asking, then routes. Runs on a server worker, never on the main thread. */
internal class BridgeService(
    private val sources: BridgeSources,
    private val token: BridgeToken,
    private val clients: BridgeClients,
    private val approval: BridgeApproval,
    private val audit: BridgeAudit,
    private val isOn: () -> Boolean,
    private val port: () -> Int? = { null },
) {

    private val reads = BridgeReads(sources)
    private val writes = BridgeWrites(sources, audit)

    fun handle(request: BridgeRequest): BridgeResponse {
        if (!isOn()) return BridgeResponse.error(503, "bridge_off", "The AI bridge is turned off on the device.")
        // A page that rebound its own name to 127.0.0.1 still sends that name as Host.
        request.header("host")?.let {
            if (!BridgeHosts.allowed(it)) {
                return BridgeResponse.error(
                    400,
                    "bad_request",
                    "The Host header must be loopback, an IP address or a .local name.",
                )
            }
        }
        // Before the token: a browser page must learn nothing, not even whether its guess was close.
        if (request.header("origin") != null) {
            return BridgeResponse.error(403, "forbidden_origin", "Requests from a browser origin are refused.")
        }
        if (request.method == "GET" && request.segments == listOf("v1", "hello")) return hello(request)
        if (!token.accepts(bearerOf(request.header("authorization")))) {
            return BridgeResponse.error(
                401,
                "unauthorized",
                "Send the token from Bugeye Settings as Authorization: Bearer <token>.",
                headers = mapOf("WWW-Authenticate" to "Bearer"),
            )
        }
        val client = BridgeClients.nameOf(request.header(BridgeClients.NAME_HEADER))
        if (!clients.touch(client)) {
            return BridgeResponse.error(429, "too_many_clients", "Five clients are already connected.")
        }
        return route(request, client) ?: notFound()
    }

    /** Answers before any token: the caller proves nothing, the bridge proves it holds the token. */
    private fun hello(request: BridgeRequest): BridgeResponse {
        val nonce = request.query["nonce"].orEmpty()
        if (!NONCE.matches(nonce)) {
            return BridgeResponse.error(400, "bad_request", "Send nonce as 32 to 128 hex characters.")
        }
        return BridgeResponse.json(200, JSONObject().put("bridge", 1).put("proof", token.proof(nonce)))
    }

    private fun route(request: BridgeRequest, client: String): BridgeResponse? {
        val segments = request.segments
        if (segments.firstOrNull() != "v1") return null
        val rest = segments.drop(1)
        return when {
            request.method == "GET" -> get(rest, request)
            else -> write(request.method, rest, request, client)
        }
    }

    private fun get(rest: List<String>, request: BridgeRequest): BridgeResponse? = when {
        rest == listOf("info") -> info()

        rest == listOf("network") -> reads.network(request.query)

        rest.size == 2 && rest[0] == "network" -> reads.call(rest[1])

        rest == listOf("events") -> reads.events(request.query)

        rest == listOf("crashes") -> reads.crashes(request.query)

        rest == listOf("flags") -> reads.flags()

        rest == listOf("mocks") -> reads.mocks()

        rest == listOf("session") -> reads.session()

        rest == listOf("audit") -> BridgeResponse.json(
            200,
            JSONObject().put("items", JSONArray(audit.entries.value.map { it.toJson() })).put("untrusted", true),
        )

        else -> null
    }

    /** A write that matches a route needs approval first; one that matches nothing is a plain 404. */
    private fun write(method: String, rest: List<String>, request: BridgeRequest, client: String): BridgeResponse? {
        val run: (() -> BridgeResponse)? = when {
            method == "PUT" && rest.size == 2 && rest[0] == "flags" -> {
                { writes.setFlag(rest[1], request.body, client) }
            }

            method == "POST" && rest == listOf("mocks") -> {
                { writes.addMock(request.body, client) }
            }

            method == "PATCH" && rest.size == 2 && rest[0] == "mocks" -> {
                { writes.setMockEnabled(rest[1], request.body, client) }
            }

            method == "DELETE" && rest.size == 2 && rest[0] == "mocks" -> {
                { writes.deleteMock(rest[1], client) }
            }

            else -> null
        }
        if (run == null) return null
        if (!approval.check(client)) {
            return BridgeResponse.error(
                403,
                "approval_required",
                "Waiting for the person at the device to allow changes. Ask them to approve the prompt in Bugeye, then retry.",
            )
        }
        return run()
    }

    private fun info(): BridgeResponse {
        val identity = sources.identity()
        val app = sources.app()
        val device = sources.device()
        val info = JSONObject()
            .put("bridge", 1)
            .put("platform", identity.platform)
            .put("appId", app.id)
            .put("appName", app.name ?: app.id)
        app.version?.let { info.put("appVersion", it) }
        app.build?.let { info.put("appBuild", it) }
        info.put("bugeyeVersion", identity.bugeyeVersion)
            .put(
                "device",
                JSONObject().put("platform", device.platform).put("osVersion", device.osVersion)
                    .put("model", device.model),
            )
            .put("port", port() ?: JSONObject.NULL)
            .put("writesApproved", approval.isApproved())
        return BridgeResponse.json(200, info)
    }

    private fun notFound() = BridgeResponse.error(404, "not_found", "There is no such endpoint.")

    private fun bearerOf(header: String?): String {
        if (header == null || header.length < BEARER.length || !header.startsWith(BEARER, ignoreCase = true)) return ""
        return header.substring(BEARER.length).trim()
    }

    private companion object {
        const val BEARER = "Bearer "
        val NONCE = Regex("^[0-9a-fA-F]{32,128}$")
    }
}

internal object BridgeHosts {
    private val IPV4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")
    private val IPV6 = Regex("^\\[[0-9a-f:.]+]$")

    fun allowed(header: String): Boolean {
        val host = header.trim().lowercase().let {
            if (it.startsWith("[")) it.substringBefore("]") + "]" else it.substringBefore(":")
        }
        return host == "localhost" || (host.endsWith(".local") && host.length > ".local".length) ||
            IPV4.matches(host) || IPV6.matches(host)
    }
}
