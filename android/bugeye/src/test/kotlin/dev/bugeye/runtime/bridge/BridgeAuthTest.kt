package dev.bugeye.runtime.bridge

import dev.bugeye.runtime.persist.Base64Codec
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BridgeAuthTest {

    @get:Rule
    val folder = TemporaryFolder()

    private var fixture: BridgeFixture? = null
    private var now = 1_000_000L

    private fun bridge() = BridgeFixture(folder.root, clock = { now }).also { fixture = it }

    @After
    fun stop() {
        fixture?.close()
    }

    @Test
    fun aMissingTokenIsRefused() {
        val reply = bridge().get("/v1/info", bearer = null)
        assertEquals(401, reply.status)
        assertEquals("unauthorized", reply.errorCode())
        assertEquals("Bearer", reply.headers["www-authenticate"])
    }

    @Test
    fun aWrongTokenIsRefused() {
        val fixture = bridge()
        val good = fixture.goodToken
        assertEquals(401, fixture.get("/v1/info", bearer = "nope").status)
        assertEquals(
            401,
            fixture.get(
                "/v1/info",
                bearer = good.dropLast(1) + (
                    if (good.last() ==
                        'A'
                    ) {
                        "B"
                    } else {
                        "A"
                    }
                    ),
            ).status,
        )
        assertEquals(401, fixture.get("/v1/info", bearer = good + "x").status)
        assertEquals(401, fixture.get("/v1/info", bearer = good.dropLast(1)).status)
        assertEquals(401, fixture.get("/v1/info", bearer = "").status)
    }

    @Test
    fun otherSchemesAreRefused() {
        val fixture = bridge()
        val reply = fixture.get(
            "/v1/info",
            bearer = null,
            headers = mapOf("Authorization" to "Basic ${fixture.goodToken}"),
        )
        assertEquals(401, reply.status)
        assertEquals(
            401,
            fixture.get("/v1/info", bearer = null, headers = mapOf("Authorization" to fixture.goodToken)).status,
        )
    }

    @Test
    fun theRightTokenIsAccepted() {
        val fixture = bridge()
        assertEquals(200, fixture.get("/v1/info").status)
        val lower = fixture.get(
            "/v1/info",
            bearer = null,
            headers = mapOf("Authorization" to "bearer ${fixture.goodToken}"),
        )
        assertEquals(200, lower.status)
    }

    @Test
    fun aRequestWithAnOriginIsRefusedEvenWithTheRightToken() {
        val fixture = bridge()
        val reply = fixture.get("/v1/info", headers = mapOf("Origin" to "https://evil.example"))
        assertEquals(403, reply.status)
        assertEquals("forbidden_origin", reply.errorCode())
        assertEquals(403, fixture.get("/v1/info", bearer = null, headers = mapOf("Origin" to "null")).status)
        assertTrue(fixture.clients.active().isEmpty())
    }

    @Test
    fun unknownPathsNeedTheTokenToo() {
        val fixture = bridge()
        assertEquals(401, fixture.get("/v1/nothing", bearer = null).status)
        val reply = fixture.get("/v1/nothing")
        assertEquals(404, reply.status)
        assertEquals("not_found", reply.errorCode())
        assertEquals(404, fixture.call("POST", "/v1/info").status)
        assertEquals(404, fixture.get("/elsewhere").status)
    }

    @Test
    fun refusesWhileTheBridgeIsOff() {
        val fixture = bridge()
        fixture.on = false
        val reply = fixture.get("/v1/info")
        assertEquals(503, reply.status)
        assertEquals("bridge_off", reply.errorCode())
    }

    @Test
    fun helloProvesTheBridgeHoldsTheTokenWithoutAskingForIt() {
        val fixture = bridge()
        val nonce = "00112233445566778899aabbccddeeff"
        val reply = fixture.get("/v1/hello?nonce=$nonce", bearer = null)
        assertEquals(200, reply.status)
        assertEquals(1, reply.json().getInt("bridge"))
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(javax.crypto.spec.SecretKeySpec(fixture.goodToken.toByteArray(), "HmacSHA256"))
        val expected = mac.doFinal(nonce.toByteArray()).joinToString("") { "%02x".format(it) }
        assertEquals(expected, reply.json().getString("proof"))
        // A different token would give a different proof, and the nonce is part of it.
        assertNotEquals(
            reply.json().getString("proof"),
            fixture.get("/v1/hello?nonce=${nonce.reversed()}", bearer = null).json().getString("proof"),
        )
        assertTrue(fixture.clients.active().isEmpty())
    }

    @Test
    fun helloRefusesABadNonceAndABrowserOriginAndWhenOff() {
        val fixture = bridge()
        for (bad in listOf("", "abc", "zz".repeat(20), "a".repeat(129))) {
            assertEquals(bad, 400, fixture.get("/v1/hello?nonce=$bad", bearer = null).status)
        }
        assertEquals(400, fixture.get("/v1/hello", bearer = null).status)
        assertEquals(
            403,
            fixture.get(
                "/v1/hello?nonce=${"a".repeat(32)}",
                bearer = null,
                headers = mapOf("Origin" to "http://x"),
            ).status,
        )
        fixture.on = false
        assertEquals(503, fixture.get("/v1/hello?nonce=${"a".repeat(32)}", bearer = null).status)
    }

    @Test
    fun constantTimeCompareMatchesOnlyEqualText() {
        assertTrue(ConstantTime.equals("abc", "abc"))
        assertFalse(ConstantTime.equals("abc", "abd"))
        assertFalse(ConstantTime.equals("abc", "abcd"))
        assertFalse(ConstantTime.equals("", "abc"))
        assertTrue(ConstantTime.equals("", ""))
        assertFalse(ConstantTime.equals("é", "e"))
    }

    @Test
    fun theTokenIs32RandomBytesInBase64Url() {
        val token = BridgeToken(File(folder.root, "t")).current()
        assertTrue(Regex("^[A-Za-z0-9_-]{43}$").matches(token))
        val standard = token.replace('-', '+').replace('_', '/') + "="
        assertEquals(32, Base64Codec.decode(standard)!!.size)
    }

    @Test
    fun theTokenSurvivesARestartAndRegenerateReplacesIt() {
        val file = File(folder.root, "bugeye/bridge-token")
        val first = BridgeToken(file).current()
        assertEquals(first, BridgeToken(file).current())
        val second = BridgeToken(file)
        val replaced = second.regenerate()
        assertNotEquals(first, replaced)
        assertEquals(replaced, BridgeToken(file).current())
        assertFalse(second.accepts(first))
        assertTrue(second.accepts(replaced))
    }

    @Test
    fun anOldTokenStopsWorkingAfterRegenerate() {
        val fixture = bridge()
        val old = fixture.goodToken
        fixture.token.regenerate()
        assertEquals(401, fixture.get("/v1/info", bearer = old).status)
        assertEquals(200, fixture.get("/v1/info").status)
    }

    @Test
    fun aDamagedTokenFileIsReplaced() {
        val file = File(folder.root, "t")
        file.writeText("short")
        val token = BridgeToken(file).current()
        assertEquals(43, token.length)
        assertEquals(token, file.readText())
    }

    @Test
    fun theTokenFileIsOwnerOnly() {
        val file = File(folder.root, "t")
        BridgeToken(file).current()
        val view = runCatching { Files.getPosixFilePermissions(file.toPath()) }.getOrNull() ?: return
        assertEquals(setOf(PermissionOwnerRead, PermissionOwnerWrite), view)
    }

    @Test
    fun aSixthClientIsRefusedUntilOneGoesQuiet() {
        val fixture = bridge()
        repeat(5) {
            assertEquals(200, fixture.get("/v1/info", headers = mapOf("X-Bugeye-Client" to "agent $it")).status)
        }
        val sixth = fixture.get("/v1/info", headers = mapOf("X-Bugeye-Client" to "agent 6"))
        assertEquals(429, sixth.status)
        assertEquals("too_many_clients", sixth.errorCode())
        assertEquals(200, fixture.get("/v1/info", headers = mapOf("X-Bugeye-Client" to "agent 3")).status)
        now += BridgeClients.IDLE_MS + 1
        assertEquals(200, fixture.get("/v1/info", headers = mapOf("X-Bugeye-Client" to "agent 6")).status)
        assertEquals(listOf("agent 6"), fixture.clients.active())
    }

    @Test
    fun clientNamesAreCutAndCleaned() {
        assertEquals(BridgeClients.UNNAMED, BridgeClients.nameOf(null))
        assertEquals(BridgeClients.UNNAMED, BridgeClients.nameOf("  \u0007 "))
        assertEquals(40, BridgeClients.nameOf("x".repeat(100)).length)
        assertEquals("ab", BridgeClients.nameOf("a\u0000b"))
    }

    private companion object {
        val PermissionOwnerRead = PosixFilePermission.OWNER_READ
        val PermissionOwnerWrite = PosixFilePermission.OWNER_WRITE
    }

    private fun withHost(fixture: BridgeFixture, host: String?): Int {
        val head = "GET /v1/info HTTP/1.1\r\n" + (host?.let { "Host: $it\r\n" } ?: "") +
            "Authorization: Bearer ${fixture.goodToken}\r\n\r\n"
        return rawExchange(fixture.port, head.toByteArray())!!.status
    }

    @Test
    fun aHostThatIsNotLoopbackAnIpOrLocalIsRefused() {
        val fixture = bridge()
        for (host in listOf(
            "127.0.0.1:47831",
            "localhost:47831",
            "localhost",
            "192.168.1.5:47831",
            "[::1]:47831",
            "pixel.local",
            "Pixel.LOCAL:47831",
        )) {
            assertEquals(host, 200, withHost(fixture, host))
        }
        for (host in listOf(
            "evil.example",
            "evil.example:47831",
            "rebind.attacker.com",
            "localhost.evil.example",
            "",
        )) {
            assertEquals(host, 400, withHost(fixture, host))
        }
    }
}
