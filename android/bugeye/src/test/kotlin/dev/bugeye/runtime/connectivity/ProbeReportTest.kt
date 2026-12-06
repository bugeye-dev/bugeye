package dev.bugeye.runtime.connectivity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProbeReportTest {

    private fun attempt(kind: ProbeKind, target: String, ok: Boolean, index: Int = 1, error: String? = null) =
        ProbeAttempt(index, kind, target, null, ok, "detail", error, 12)

    @Test
    fun hostFromAcceptsHostsPathsAndUrls() {
        assertEquals("example.com", ProbeTarget.hostFrom("example.com"))
        assertEquals("example.com", ProbeTarget.hostFrom("  Example.com/some/path "))
        assertEquals("api.example.com", ProbeTarget.hostFrom("https://api.example.com:8443/a?token=secret#x"))
        assertEquals("example.com", ProbeTarget.hostFrom("https://user:pw@example.com/"))
    }

    @Test
    fun hostFromRejectsWhatIsNotAHost() {
        assertNull(ProbeTarget.hostFrom(""))
        assertNull(ProbeTarget.hostFrom("localhost"))
        assertNull(ProbeTarget.hostFrom("https:///path"))
    }

    @Test
    fun talliesSkipKindsThatDidNotRun() {
        val tallies = ProbeReport.tallyByKind(
            listOf(
                attempt(ProbeKind.APP, "h", true),
                attempt(ProbeKind.APP, "h", false),
                attempt(ProbeKind.IP, "1.1.1.1", true),
            ),
        )
        assertEquals(listOf("1/2", "1/1"), tallies.map { it.text })
        assertFalse(tallies[0].allGood)
        assertTrue(tallies[1].allGood)
    }

    @Test
    fun addressRowsPairDefaultWithTls12() {
        val rows = ProbeReport.byAddress(
            listOf(
                attempt(ProbeKind.IP, "1.1.1.1", true),
                attempt(ProbeKind.IP_TLS12, "1.1.1.1", false),
                attempt(ProbeKind.APP, "host", true),
            ),
        )
        assertEquals(1, rows.size)
        assertEquals("1/1", rows[0].default.text)
        assertEquals("0/1", rows[0].tls12.text)
    }

    @Test
    fun theTextReportListsSummaryAndEveryAttempt() {
        val state = ProbeState(
            host = "example.test",
            resolvedIps = listOf("1.1.1.1"),
            attempts = listOf(
                attempt(ProbeKind.APP, "example.test", true, 1),
                attempt(ProbeKind.IP, "1.1.1.1", false, 2, error = "The server refused the connection."),
            ),
        )
        val text = ProbeReport.text(state, listOf("Network: Wi-Fi"))
        assertTrue(text, "Host: example.test" in text)
        assertTrue("Network: Wi-Fi" in text)
        assertTrue("Resolved IPs (1): 1.1.1.1" in text)
        assertTrue("#1 APP → example.test ok" in text)
        assertTrue("#2 IP → 1.1.1.1 FAIL 12ms  The server refused the connection.  [detail]" in text)
    }

    @Test
    fun snapshotRowsDescribeTheNetworkInWords() {
        val snapshot = NetworkSnapshot(
            connected = true,
            transports = listOf("Wi-Fi", "VPN"),
            validated = true,
            metered = true,
            vpn = true,
            ipv4 = true,
            ipv6 = false,
        )
        assertEquals("Wi-Fi + VPN", snapshot.headline)
        assertTrue("Metered: Yes" in snapshot.reportLines())
        assertTrue("VPN: On" in snapshot.reportLines())
        assertTrue("Addresses: IPv4" in snapshot.reportLines())
        assertEquals(listOf("Network: No network"), NetworkSnapshot().reportLines())
        assertTrue("Internet: Not reported before Android 6" in snapshot.copy(validated = null).reportLines())
    }

    private fun failure(index: Int, ip: String) =
        ProbeAttempt(index, ProbeKind.IP, ip, ip, false, "detail", "No route.", 1)

    @Test
    fun identicalFailuresFoldIntoOneItem() {
        val items = ProbeReport.items(
            listOf(
                attempt(ProbeKind.APP, "host", true, index = 1),
                failure(2, "2600::1"),
                failure(3, "2600::2"),
                failure(4, "2600::1"),
            ),
        )
        assertEquals(2, items.size)
        val group = items[1] as AttemptItem.FailureGroup
        assertEquals("No route · IPv6 · 2 addresses · 3 attempts", group.title)
    }

    @Test
    fun aLoneFailureStaysARow() {
        val items = ProbeReport.items(listOf(failure(1, "1.2.3.4"), failure(2, "2600::1")))
        assertTrue(items.all { it is AttemptItem.Single })
    }
}
