package dev.bugeye.runtime.bridge

import dev.bugeye.runtime.persist.settle
import java.net.ConnectException
import java.net.InetAddress
import java.net.Socket
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BridgeControllerTest {

    @get:Rule
    val folder = TemporaryFolder()

    private class Memory(override var chosen: Boolean? = null) : BridgeSwitch

    private var controller: BridgeController? = null
    private var fixture: BridgeFixture? = null

    @After
    fun stop() {
        controller?.setEnabled(false)
        settle()
        fixture?.close()
    }

    private fun make(
        switch: BridgeSwitch = Memory(),
        default: () -> Boolean = { false },
        wall: () -> Long = System::currentTimeMillis,
        monotonic: () -> Long = System::currentTimeMillis,
    ): BridgeController {
        val parts = BridgeFixture(folder.root).also { fixture = it }
        parts.close()
        return BridgeController(
            directory = parts.directory,
            switch = switch,
            configDefault = default,
            sources = parts.sources,
            clock = wall,
            monotonic = monotonic,
            serverFactory = { BridgeServer(it, ports = 0..0) },
        ).also { controller = it }
    }

    private fun listening(port: Int?): Boolean = try {
        Socket(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), port!!).close()
        true
    } catch (_: ConnectException) {
        false
    }

    @Test
    fun isOffByDefaultAndOpensNoPort() {
        val bridge = make()
        bridge.refresh()
        settle()
        assertFalse(bridge.enabled.value)
        assertNull(bridge.port.value)
        assertNull(bridge.tokenText.value)
        assertFalse(folder.root.walkTopDown().any { it.name == BridgeToken.FILE_NAME })
    }

    @Test
    fun theConfigDefaultTurnsItOnUntilTheUserSaysOtherwise() {
        val switch = Memory()
        val bridge = make(switch, default = { true })
        bridge.refresh()
        settle()
        assertTrue(bridge.enabled.value)
        assertNotNull(bridge.port.value)
        bridge.setEnabled(false)
        settle()
        assertEquals(false, switch.chosen)
        bridge.refresh()
        settle()
        assertFalse(bridge.enabled.value)
    }

    @Test
    fun theUsersChoiceBeatsAConfigThatSaysOff() {
        val bridge = make(Memory(chosen = true), default = { false })
        bridge.refresh()
        settle()
        assertTrue(bridge.enabled.value)
    }

    @Test
    fun switchingOnMakesTheTokenAndServes() {
        val bridge = make()
        bridge.setEnabled(true)
        settle()
        val port = bridge.port.value
        assertNotNull(port)
        assertEquals(43, bridge.tokenText.value!!.length)
        val reply = rawExchange(
            port!!,
            "GET /v1/info HTTP/1.1\r\nAuthorization: Bearer ${bridge.tokenText.value}\r\n\r\n".toByteArray(),
        )!!
        assertEquals(200, reply.status)
        assertEquals("android", reply.json().getString("platform"))
    }

    @Test
    fun switchingOffClosesThePortAndForgetsClients() {
        val bridge = make()
        bridge.setEnabled(true)
        settle()
        val port = bridge.port.value
        val token = bridge.tokenText.value
        rawExchange(port!!, "GET /v1/info HTTP/1.1\r\nAuthorization: Bearer $token\r\n\r\n".toByteArray())
        assertEquals(1, bridge.clients.active().size)
        bridge.setEnabled(false)
        settle()
        assertFalse(listening(port))
        assertNull(bridge.port.value)
        assertNull(bridge.tokenText.value)
        assertTrue(bridge.clients.active().isEmpty())
    }

    @Test
    fun theTokenIsKeptAcrossOffAndOn() {
        val bridge = make()
        bridge.setEnabled(true)
        settle()
        val first = bridge.tokenText.value
        bridge.setEnabled(false)
        settle()
        bridge.setEnabled(true)
        settle()
        assertEquals(first, bridge.tokenText.value)
    }

    @Test
    fun regenerateGivesANewTokenAndEndsConnections() {
        val bridge = make()
        bridge.setEnabled(true)
        settle()
        val old = bridge.tokenText.value
        val port = bridge.port.value!!
        rawExchange(port, "GET /v1/info HTTP/1.1\r\nAuthorization: Bearer $old\r\n\r\n".toByteArray())
        bridge.regenerateToken()
        settle()
        assertTrue(bridge.tokenText.value != old)
        assertTrue(bridge.clients.active().isEmpty())
        val refused = rawExchange(port, "GET /v1/info HTTP/1.1\r\nAuthorization: Bearer $old\r\n\r\n".toByteArray())!!
        assertEquals(401, refused.status)
    }

    @Test
    fun theApprovalHourFollowsTheMonotonicClockNotTheWallClock() {
        var wall = 1_000L
        var tick = 0L
        val bridge = make(wall = { wall }, monotonic = { tick })
        bridge.approval.check("agent")
        bridge.approval.approve()
        // Setting the phone's date forward must not end the approval.
        wall += 2 * BridgeApproval.TTL_MS
        assertTrue(bridge.approval.isApproved())
        tick += BridgeApproval.TTL_MS
        assertFalse(bridge.approval.isApproved())
    }

    @Test
    fun regeneratingTheTokenClosesAnOpenPrompt() {
        val bridge = make(switch = Memory(true))
        bridge.refresh()
        settle()
        bridge.approval.check("agent")
        assertEquals("agent", bridge.approval.pending.value)
        bridge.regenerateToken()
        settle()
        assertNull(bridge.approval.pending.value)
    }
}
