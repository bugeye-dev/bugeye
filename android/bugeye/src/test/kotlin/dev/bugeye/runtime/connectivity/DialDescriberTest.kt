package dev.bugeye.runtime.connectivity

import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateExpiredException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLProtocolException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DialDescriberTest {

    private fun kind(error: Throwable) = DialDescriber.describe(error).kind

    @Test
    fun unknownHostIsDns() {
        val failure = DialDescriber.describe(UnknownHostException("no.such.host"))
        assertEquals(FailureKind.DNS, failure.kind)
        assertTrue(failure.text, "looked up" in failure.text)
    }

    @Test
    fun connectAndReadTimeoutsReadDifferently() {
        val connect = DialDescriber.describe(SocketTimeoutException("connect timed out"))
        val read = DialDescriber.describe(SocketTimeoutException("Read timed out"))
        assertEquals(FailureKind.TIMEOUT, connect.kind)
        assertEquals(FailureKind.TIMEOUT, read.kind)
        assertTrue("Connecting" in connect.text)
        assertTrue("did not answer" in read.text)
    }

    @Test
    fun refusedAndUnreachableAreTold() {
        assertEquals(FailureKind.REFUSED, kind(ConnectException("Connection refused")))
        assertEquals(FailureKind.UNREACHABLE, kind(ConnectException("Network is unreachable")))
        assertEquals(FailureKind.UNREACHABLE, kind(ConnectException("failed to connect")))
    }

    @Test
    fun certificateProblemsAreSeparated() {
        assertEquals(FailureKind.EXPIRED, kind(SSLHandshakeException("bad").initCause(CertificateExpiredException())))
        assertEquals(
            FailureKind.UNTRUSTED,
            kind(
                SSLHandshakeException(
                    "bad",
                ).initCause(CertPathValidatorException("Trust anchor for certification path not found.")),
            ),
        )
        assertEquals(FailureKind.HOSTNAME, kind(SSLPeerUnverifiedException("Hostname a.test not verified")))
    }

    @Test
    fun aCutHandshakeIsAResetNotAGenericFailure() {
        val failure = DialDescriber.describe(SSLProtocolException("Connection reset by peer"))
        assertEquals(FailureKind.RESET, failure.kind)
        assertTrue(failure.text, "handshake" in failure.text)
        assertEquals(FailureKind.RESET, kind(SocketException("Connection reset")))
    }

    @Test
    fun protocolMismatchIsNamed() {
        assertEquals(
            FailureKind.PROTOCOL,
            kind(SSLHandshakeException("Client requested protocol version TLSv1 not enabled")),
        )
    }

    @Test
    fun aWrappedCauseIsFound() {
        assertEquals(FailureKind.DNS, kind(IOException("outer", UnknownHostException("x"))))
    }

    @Test
    fun anythingElseKeepsItsMessage() {
        val failure = DialDescriber.describe(IOException("odd"))
        assertEquals(FailureKind.OTHER, failure.kind)
        assertTrue("odd" in failure.text)
    }

    @Test
    fun tlsVersionDropsThePrefix() {
        assertEquals("1.3", DialDescriber.tlsVersion("TLSv1.3"))
        assertEquals("1.2", DialDescriber.tlsVersion("TLSv1.2"))
    }

    @Test
    fun technicalNamesTheException() {
        assertEquals(
            "ConnectException: Connection refused",
            DialDescriber.technical(ConnectException("Connection refused")),
        )
    }
}
