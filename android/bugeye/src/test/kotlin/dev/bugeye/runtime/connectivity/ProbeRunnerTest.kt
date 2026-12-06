package dev.bugeye.runtime.connectivity

import java.net.UnknownHostException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProbeRunnerTest {

    private class FakeDialer(
        private val ips: List<String> = listOf("1.1.1.1", "2.2.2.2"),
        private val failIp: String? = null,
        private val dnsError: Exception? = null,
    ) : Dialer {
        val calls = mutableListOf<String>()

        override fun resolve(host: String): List<String> {
            calls += "resolve"
            dnsError?.let { throw it }
            return ips
        }

        override fun dialApp(host: String, tls12: Boolean): ProbeAttempt {
            calls += if (tls12) "app12" else "app"
            return result(if (tls12) ProbeKind.APP_TLS12 else ProbeKind.APP, host, ok = true)
        }

        override fun dialIp(ip: String, host: String, tls12: Boolean): ProbeAttempt {
            calls += "ip $ip $tls12"
            return result(if (tls12) ProbeKind.IP_TLS12 else ProbeKind.IP, ip, ok = ip != failIp)
        }

        private fun result(kind: ProbeKind, target: String, ok: Boolean) =
            ProbeAttempt(0, kind, target, null, ok, "", if (ok) null else "cut", 5)
    }

    private fun runner(dialer: Dialer, job: Job = Job()) =
        ProbeRunner(dialer, CoroutineScope(Dispatchers.Unconfined + job), Dispatchers.Unconfined, clock = { 42L })

    @Test
    fun nothingRunsUntilStarted() {
        val dialer = FakeDialer()
        val runner = runner(dialer)
        assertTrue(dialer.calls.isEmpty())
        assertFalse(runner.state.value.running)
    }

    @Test
    fun aPassDialsTheAppPathThenEachAddress() = runBlocking {
        val dialer = FakeDialer()
        val runner = runner(dialer)
        runner.start("example.test", 2)
        val state = runner.state.value
        assertFalse(state.running)
        assertEquals(listOf("1.1.1.1", "2.2.2.2"), state.resolvedIps)
        // 2 + 2 app dials, then 2 rounds of both TLS modes for each of 2 addresses.
        assertEquals(4 + 8, state.attempts.size)
        assertEquals((1..12).toList(), state.attempts.map { it.index })
        assertEquals(listOf("resolve", "app", "app", "app12", "app12"), dialer.calls.take(5))
        assertEquals("Done — 12/12 ok", state.status)
        assertEquals(42L, state.startedAtMillis)
    }

    @Test
    fun aFailedLookupIsTheOnlyAttempt() = runBlocking {
        val dialer = FakeDialer(dnsError = UnknownHostException("x"))
        val runner = runner(dialer)
        runner.start("nope.test", 3)
        val state = runner.state.value
        assertEquals(1, state.attempts.size)
        assertFalse(state.attempts.single().ok)
        assertTrue(state.attempts.single().error!!.contains("looked up"))
        assertEquals(listOf("resolve"), dialer.calls)
        assertEquals("Done — 0/1 ok", state.status)
    }

    @Test
    fun failuresAreCountedPerAddress() = runBlocking {
        val runner = runner(FakeDialer(failIp = "2.2.2.2"))
        runner.start("example.test", 1)
        val rows = ProbeReport.byAddress(runner.state.value.attempts)
        assertEquals("2/2", rows.first { it.address == "1.1.1.1" }.default.text)
        assertEquals("0/2", rows.first { it.address == "2.2.2.2" }.default.text)
    }

    @Test
    fun anAddressListIsCappedAtTwelve() = runBlocking {
        val many = (1..20).map { "10.0.0.$it" }
        val runner = runner(FakeDialer(ips = many))
        runner.start("example.test", 1)
        assertEquals(12, ProbeReport.byAddress(runner.state.value.attempts).size)
    }

    @Test
    fun startIsIgnoredWhileRunning() {
        val fake = FakeDialer()
        lateinit var runner: ProbeRunner
        val dialer = object : Dialer by fake {
            override fun dialApp(host: String, tls12: Boolean): ProbeAttempt {
                runner.start("again.test", 1)
                return fake.dialApp(host, tls12)
            }
        }
        runner = runner(dialer)
        runner.start("example.test", 1)
        assertEquals(1, fake.calls.count { it == "resolve" })
        assertEquals("example.test", runner.state.value.host)
    }

    @Test
    fun cancelStopsThePassAndKeepsWhatRan() {
        lateinit var runner: ProbeRunner
        val fake = FakeDialer()
        val dialer = object : Dialer by fake {
            override fun dialApp(host: String, tls12: Boolean): ProbeAttempt {
                runner.cancel()
                return fake.dialApp(host, tls12)
            }
        }
        runner = runner(dialer)
        runner.start("example.test", 5)
        val state = runner.state.value
        assertFalse(state.running)
        assertEquals("Cancelled", state.status)
        assertTrue(state.attempts.isEmpty())
        assertEquals(1, fake.calls.count { it == "app" })
    }
}
