package dev.bugeye.runtime.bridge

import dev.bugeye.flags.Flag
import dev.bugeye.mocking.MockAction
import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture
import dev.bugeye.runtime.crashes.CrashEntry
import dev.bugeye.runtime.events.EventEntry
import dev.bugeye.runtime.events.EventValues
import dev.bugeye.runtime.export.ExportFixtures
import dev.bugeye.runtime.mocking.MockRule
import dev.bugeye.runtime.persist.settle
import dev.bugeye.runtime.persist.waitUntil
import dev.bugeye.runtime.privacy.Redactor
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BridgeReadsTest {

    @get:Rule
    val folder = TemporaryFolder()

    private var fixture: BridgeFixture? = null

    private val bridge: BridgeFixture by lazy { BridgeFixture(folder.root).also { fixture = it } }

    @After
    fun stop() {
        fixture?.close()
    }

    private val secret = "s3cr3t-marker-9f2"

    private fun call(id: Long, at: Long = ExportFixtures.BASE + id, block: (HttpExchange) -> HttpExchange = { it }) =
        block(ExportFixtures.exchange(id, at = at)).also { bridge.traffic.add(it) }

    @Test
    fun infoDescribesTheApp() {
        val info = bridge.get("/v1/info").json()
        assertEquals(
            setOf(
                "bridge", "platform", "appId", "appName", "appVersion", "appBuild", "bugeyeVersion",
                "device", "port", "writesApproved",
            ),
            info.keys().asSequence().toSet(),
        )
        assertEquals(1, info.getInt("bridge"))
        assertEquals("android", info.getString("platform"))
        assertEquals("dev.example", info.getString("appId"))
        assertEquals("Example", info.getString("appName"))
        assertEquals("1.2.3", info.getString("appVersion"))
        assertEquals("7", info.getString("appBuild"))
        assertEquals("0.1.0", info.getString("bugeyeVersion"))
        assertEquals(bridge.port, info.getInt("port"))
        val device = info.getJSONObject("device")
        assertEquals(setOf("platform", "osVersion", "model"), device.keys().asSequence().toSet())
        assertEquals("Pixel Test", device.getString("model"))
        assertFalse(info.getBoolean("writesApproved"))
    }

    @Test
    fun networkListsNewestFirstWithTheSpecSummary() {
        call(1)
        call(2) { it.copy(method = "POST", responseCode = 500, durationMillis = 2_500) }
        val reply = bridge.get("/v1/network")
        assertEquals(200, reply.status)
        assertTrue(reply.json().getBoolean("untrusted"))
        val items = reply.items()
        assertEquals(2, items.length())
        val newest = items.getJSONObject(0)
        assertEquals(
            setOf("id", "method", "url", "status", "durationMs", "mocked", "timestamp"),
            newest.keys().asSequence().toSet(),
        )
        assertEquals("POST", newest.getString("method"))
        assertEquals(500, newest.getInt("status"))
        assertEquals(2_500, newest.getLong("durationMs"))
        assertFalse(newest.getBoolean("mocked"))
        assertEquals(ExportFixtures.BASE + 2, newest.getLong("timestamp"))
        assertEquals("00000002-0001-4000-8000-000000000002", newest.getString("id"))
    }

    @Test
    fun networkFiltersByStatusQueryAndSince() {
        call(1)
        call(2) { it.copy(responseCode = 503) }
        call(3) { it.copy(durationMillis = 1_500) }
        call(4) {
            it.copy(
                url = "https://other.test/x",
                mock = HttpExchange.MockRecord("a0000000-0000-4000-8000-000000000001", "r", MockAction.RESPOND, 0),
            )
        }
        fun ids(query: String) = bridge.get("/v1/network?$query").items().let { a ->
            (0 until a.length()).map { a.getJSONObject(it).getString("id").substring(0, 8).trimStart('0') }
        }
        assertEquals(listOf("2"), ids("status=failed"))
        assertEquals(listOf("3"), ids("status=slow"))
        assertEquals(listOf("4"), ids("status=mocked"))
        assertEquals(listOf("4"), ids("q=other.test"))
        assertEquals(listOf("2"), ids("q=503"))
        assertEquals(listOf("4", "3"), ids("since=${ExportFixtures.BASE + 2}"))
        assertEquals(listOf("4", "3"), ids("limit=2"))
    }

    @Test
    fun limitDefaultsToFiftyAndStopsAtTwoHundred() {
        repeat(260) { call(it + 1L) }
        assertEquals(50, bridge.get("/v1/network").items().length())
        assertEquals(200, bridge.get("/v1/network?limit=999").items().length())
        assertEquals(1, bridge.get("/v1/network?limit=1").items().length())
    }

    @Test
    fun badQueryValuesAreRefused() {
        for (path in listOf(
            "/v1/network?limit=0",
            "/v1/network?limit=x",
            "/v1/network?status=nope",
            "/v1/network?since=soon",
            "/v1/events?limit=-1",
            "/v1/crashes?limit=a",
        )) {
            val reply = bridge.get(path)
            assertEquals(path, 400, reply.status)
            assertEquals("bad_request", reply.errorCode())
        }
    }

    @Test
    fun oneCallIsTheSpecExchange() {
        call(7) {
            it.copy(
                requestHeaders = listOf("Authorization" to "Bearer $secret", "Accept" to "application/json"),
                requestBody = BodyCapture.Captured("{\"user\":\"ann\",\"password\":\"$secret\"}", 40),
                responseBody = BodyCapture.Captured("{\"access_token\":\"$secret\",\"ok\":true}", 40),
                responseHeaders = listOf("Content-Type" to "application/json", "Set-Cookie" to "sid=$secret"),
            )
        }
        val reply = bridge.get("/v1/network/00000007-0001-4000-8000-000000000007")
        assertEquals(200, reply.status)
        val json = reply.json()
        assertTrue(json.getBoolean("untrusted"))
        assertEquals("completed", json.getString("state"))
        assertEquals(ExportFixtures.BASE + 7, json.getLong("startedAt"))
        assertEquals("GET", json.getJSONObject("request").getString("method"))
        assertEquals("OK", json.getJSONObject("response").getString("statusText"))
        assertEquals(200, json.getJSONObject("response").getInt("status"))
        assertEquals("captured", json.getJSONObject("request").getJSONObject("body").getString("state"))
        assertFalse(reply.text.contains(secret))
        assertTrue(reply.text.contains("ann"))
        assertEquals(
            "ann",
            JSONObject(json.getJSONObject("request").getJSONObject("body").getString("text")).getString("user"),
        )
    }

    @Test
    fun anExchangeFollowsTheSpecStateRules() {
        call(1) {
            it.copy(state = HttpExchange.State.IN_FLIGHT, responseCode = null, responseBody = BodyCapture.Pending)
        }
        call(2) { it.copy(error = "boom", state = HttpExchange.State.FAILED, responseCode = null) }
        val flight = bridge.get("/v1/network/00000001-0001-4000-8000-000000000001").json()
        assertEquals("inFlight", flight.getString("state"))
        assertFalse(flight.has("durationMs"))
        assertFalse(flight.has("response"))
        val failed = bridge.get("/v1/network/00000002-0001-4000-8000-000000000002").json()
        assertEquals("failed", failed.getString("state"))
        assertEquals("boom", failed.getString("error"))
        assertTrue(failed.has("durationMs"))
        assertFalse(failed.has("response"))
    }

    @Test
    fun aMockedCallCarriesItsRule() {
        call(1) {
            it.copy(
                mock = HttpExchange.MockRecord("a0000000-0000-4000-8000-000000000001", "Slow", MockAction.RESPOND, 30),
            )
        }
        val mock = bridge.get("/v1/network/00000001-0001-4000-8000-000000000001").json().getJSONObject("mock")
        assertEquals("a0000000-0000-4000-8000-000000000001", mock.getString("ruleId"))
        assertEquals("respond", mock.getString("action"))
        assertEquals(30, mock.getLong("delayMs"))
    }

    @Test
    fun bodiesAreCappedAt256KiBWithATruncatedFlag() {
        val big = "x".repeat(300 * 1024)
        call(1) { it.copy(responseBody = BodyCapture.Captured(big, big.length.toLong())) }
        val body = bridge.get("/v1/network/00000001-0001-4000-8000-000000000001").json()
            .getJSONObject("response").getJSONObject("body")
        assertTrue(body.getBoolean("truncated"))
        assertEquals("truncated", body.getString("state"))
        assertTrue(body.getString("text").toByteArray().size <= 256 * 1024)
        assertEquals(big.length.toLong(), body.getLong("byteCount"))
    }

    @Test
    fun aBigBinaryBodyIsCutLikeTextAndFlagged() {
        val encoded = java.util.Base64.getEncoder().encodeToString(ByteArray(400 * 1024) { 7 })
        call(1) { it.copy(responseBody = BodyCapture.Binary(400L * 1024, encoded)) }
        val body = bridge.get("/v1/network/00000001-0001-4000-8000-000000000001").json()
            .getJSONObject("response").getJSONObject("body")
        assertTrue(body.getBoolean("truncated"))
        assertEquals("base64", body.getString("encoding"))
        assertTrue(body.getString("text").length <= 256 * 1024)
        assertEquals(400L * 1024, body.getLong("byteCount"))
    }

    @Test
    fun aStatusQueryMatchesTheExactCodeOnly() {
        call(1) { it.copy(responseCode = 418) }
        assertEquals(1, bridge.get("/v1/network?q=418").items().length())
        assertEquals(0, bridge.get("/v1/network?q=41").items().length())
        assertEquals(0, bridge.get("/v1/network?q=4180").items().length())
    }

    @Test
    fun aSmallBodyHasNoTruncatedFlag() {
        call(1)
        val body = bridge.get("/v1/network/00000001-0001-4000-8000-000000000001").json()
            .getJSONObject("response").getJSONObject("body")
        assertFalse(body.has("truncated"))
    }

    @Test
    fun anUnknownCallIsNotFound() {
        val reply = bridge.get("/v1/network/00000009-0001-4000-8000-000000000009")
        assertEquals(404, reply.status)
        assertEquals("not_found", reply.errorCode())
        assertEquals(404, bridge.get("/v1/network/whatever").status)
    }

    @Test
    fun searchCannotProbeAMaskedSecret() {
        call(1) { it.copy(url = "https://api.example.test/v1?access_token=$secret") }
        assertEquals(0, bridge.get("/v1/network?q=$secret").items().length())
        assertEquals(1, bridge.get("/v1/network?q=api.example").items().length())
    }

    @Test
    fun eventsListNewestFirstAndFilter() {
        bridge.events.add(EventEntry("first", EventValues.properties(mapOf("a" to 1)), timestampMillis = 100))
        bridge.events.add(
            EventEntry(
                "second",
                EventValues.properties(mapOf("password" to secret, "k" to "v")),
                timestampMillis = 200,
            ),
        )
        val reply = bridge.get("/v1/events")
        assertTrue(reply.json().getBoolean("untrusted"))
        val items = reply.items()
        assertEquals("second", items.getJSONObject(0).getString("name"))
        assertTrue(
            items.getJSONObject(
                0,
            ).keys().asSequence().toSet().containsAll(listOf("id", "timestamp", "name", "properties")),
        )
        assertFalse(reply.text.contains(secret))
        assertEquals(1, bridge.get("/v1/events?q=first").items().length())
        assertEquals(0, bridge.get("/v1/events?q=$secret").items().length())
        assertEquals(1, bridge.get("/v1/events?since=150").items().length())
        assertEquals(1, bridge.get("/v1/events?limit=1").items().length())
    }

    @Test
    fun crashesListNewestFirstAndAreMasked() {
        bridge.crashes.add(entry("old", "first"))
        bridge.crashes.add(entry("new", "failed with {\"password\":\"$secret\"}"))
        settle()
        val reply = bridge.get("/v1/crashes")
        assertTrue(reply.json().getBoolean("untrusted"))
        val items = reply.items()
        assertEquals(2, items.length())
        assertEquals("new", items.getJSONObject(0).getString("type"))
        assertEquals("uncaught", items.getJSONObject(0).getString("kind"))
        assertFalse(reply.text.contains(secret))
        assertEquals(1, bridge.get("/v1/crashes?limit=1").items().length())
    }

    private fun entry(type: String, message: String) = CrashEntry(
        kind = CrashEntry.Kind.UNCAUGHT,
        type = type,
        message = message,
        stackTrace = "at x.y($message)",
        threadName = "main",
        outcome = CrashEntry.Outcome.FATAL,
    )

    @Test
    fun flagsListDefinitionsWithCurrentValues() {
        bridge.flags.register(listOf(Flag("a", "Alpha", "first", false), Flag("b", "Beta", "", true)))
        bridge.flags.set("a", true)
        val reply = bridge.get("/v1/flags")
        assertTrue(reply.json().getBoolean("untrusted"))
        val items = reply.items()
        val a = items.getJSONObject(0)
        assertEquals("a", a.getString("key"))
        assertEquals("Alpha", a.getString("title"))
        assertEquals("first", a.getString("description"))
        assertFalse(a.getBoolean("defaultValue"))
        assertTrue(a.getBoolean("enabled"))
        val b = items.getJSONObject(1)
        assertFalse(b.has("description"))
        assertTrue(b.getBoolean("defaultValue"))
        assertTrue(b.getBoolean("enabled"))
        assertEquals(setOf("key", "title", "description", "defaultValue", "enabled"), a.keys().asSequence().toSet())
        assertEquals(setOf("items", "untrusted"), reply.json().keys().asSequence().toSet())
    }

    @Test
    fun mocksListSpecRulesMasked() {
        bridge.mocks.upsert(
            MockRule(
                name = "login",
                match = MockRule.Match(url = MockRule.UrlMatch(value = "/login")),
                action = MockRule.Action.Respond(
                    200,
                    listOf(dev.bugeye.runtime.mocking.MockHeader("Authorization", "Bearer $secret")),
                    "{\"token\":\"$secret\",\"name\":\"ann\"}",
                ),
            ),
        )
        waitUntil { bridge.mocks.rules.value.isNotEmpty() }
        val reply = bridge.get("/v1/mocks")
        assertTrue(reply.json().getBoolean("untrusted"))
        val rule = reply.items().getJSONObject(0)
        assertEquals("login", rule.getString("name"))
        assertEquals("respond", rule.getJSONObject("action").getString("type"))
        assertFalse(reply.text.contains(secret))
        assertTrue(reply.text.contains("ann"))
    }

    @Test
    fun theSessionIsAMaskedBugeyeZip() {
        call(1) { it.copy(requestHeaders = listOf("Authorization" to "Bearer $secret")) }
        bridge.events.add(EventEntry.from("e", mapOf("password" to secret)))
        val reply = bridge.get("/v1/session")
        assertEquals(200, reply.status)
        assertEquals("application/zip", reply.headers["content-type"])
        val names = mutableListOf<String>()
        val everything = StringBuilder()
        ZipInputStream(ByteArrayInputStream(reply.body)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                names += entry.name
                everything.append(String(zip.readBytes()))
            }
        }
        assertTrue("manifest.json" in names)
        assertTrue("network.har" in names)
        assertTrue(everything.contains("\"masked\": true") || everything.contains("\"masked\":true"))
        assertFalse(everything.contains(secret))
        // The file is removed once sent.
        waitUntil { bridge.exportFolder().listFiles().orEmpty().isEmpty() }
    }

    @Test
    fun theSessionMasksCrashTextAndFailedCallErrors() {
        bridge.crashes.add(entry("Boom", "refresh failed: refresh_token=$secret"))
        call(1) { it.copy(error = "failed: token=$secret", state = HttpExchange.State.FAILED, responseCode = null) }
        settle()
        val reply = bridge.get("/v1/session")
        val files = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(reply.body)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                files[entry.name] = String(zip.readBytes())
            }
        }
        assertFalse(files.getValue("crashes.jsonl").contains(secret))
        assertTrue(
            files.getValue("crashes.jsonl").lines().filter { it.contains("refresh_token") }.all {
                Redactor.MASK in org.json.JSONObject(it).getString("message")
            },
        )
        assertFalse(files.getValue("network.har").contains(secret))
        assertTrue(files.getValue("network.har").contains("_error"))
    }

    @Test
    fun noEndpointEverCarriesASecret() {
        call(1) {
            it.copy(
                url = "https://u:$secret@api.example.test/v1?access_token=$secret&api_key=$secret",
                requestHeaders = listOf(
                    "Authorization" to "Bearer $secret",
                    "Cookie" to "sid=$secret",
                    "X-Api-Key" to secret,
                    "Content-Type" to "application/x-www-form-urlencoded",
                ),
                requestBody = BodyCapture.Captured("password=$secret&user=ann", 30),
                responseHeaders = listOf("Set-Cookie" to "sid=$secret", "Content-Type" to "application/json"),
                responseBody = BodyCapture.Captured("{\"refresh_token\":\"$secret\"}", 30),
            )
        }
        bridge.events.add(EventEntry.from("login", mapOf("token" to secret, "nested" to mapOf("password" to secret))))
        bridge.crashes.add(entry("Boom", "token=$secret"))
        settle()
        for (path in listOf(
            "/v1/network",
            "/v1/network/00000001-0001-4000-8000-000000000001",
            "/v1/events",
            "/v1/crashes",
            "/v1/flags",
            "/v1/mocks",
            "/v1/info",
        )) {
            bridge.get(path).text.let { assertFalse(path + it, it.contains(secret)) }
        }
    }
}
