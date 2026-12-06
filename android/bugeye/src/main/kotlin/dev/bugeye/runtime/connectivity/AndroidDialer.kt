package dev.bugeye.runtime.connectivity

import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** Real network probes. Blocking, so callers keep them off the main thread. */
internal class AndroidDialer : Dialer {

    override fun resolve(host: String): List<String> {
        val executor = Executors.newSingleThreadExecutor()
        try {
            // The system resolver has no timeout of its own.
            val lookup = executor.submit<List<String>> {
                InetAddress.getAllByName(host).mapNotNull { it.hostAddress }.distinct()
            }
            return try {
                lookup.get(TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
            } catch (e: java.util.concurrent.ExecutionException) {
                throw e.cause ?: e
            } catch (e: java.util.concurrent.TimeoutException) {
                throw java.net.SocketTimeoutException("connect timed out while resolving $host")
            }
        } finally {
            executor.shutdownNow()
        }
    }

    override fun dialApp(host: String, tls12: Boolean): ProbeAttempt {
        val kind = if (tls12) ProbeKind.APP_TLS12 else ProbeKind.APP
        val factory = RecordingSocketFactory(SSLSocketFactory.getDefault() as SSLSocketFactory, tls12)
        val start = System.nanoTime()
        return try {
            val connection = URL("https://$host/").openConnection() as HttpsURLConnection
            try {
                connection.sslSocketFactory = factory
                connection.requestMethod = "HEAD"
                connection.connectTimeout = TIMEOUT_MS
                connection.readTimeout = TIMEOUT_MS
                connection.useCaches = false
                connection.instanceFollowRedirects = false
                val code = connection.responseCode
                attempt(kind, host, factory.remoteIp, true, "HTTP $code · ${factory.negotiated()}", null, start)
            } finally {
                connection.disconnect()
            }
        } catch (e: Exception) {
            failed(kind, host, factory.remoteIp, e, start)
        }
    }

    override fun dialIp(ip: String, host: String, tls12: Boolean): ProbeAttempt {
        val kind = if (tls12) ProbeKind.IP_TLS12 else ProbeKind.IP
        val start = System.nanoTime()
        val raw = Socket()
        return try {
            // An IP literal is parsed, not looked up.
            raw.connect(InetSocketAddress(InetAddress.getByName(ip), HTTPS_PORT), TIMEOUT_MS)
            raw.soTimeout = TIMEOUT_MS
            val connectedAt = System.nanoTime()
            val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(raw, host, HTTPS_PORT, true)
                as SSLSocket
            if (tls12) tls.enabledProtocols = arrayOf(TLS12)
            tls.startHandshake()
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, tls.session)) {
                throw SSLPeerUnverifiedException("Hostname $host not verified")
            }
            val handshakeAt = System.nanoTime()
            val detail = "connect ${millis(start, connectedAt)}ms · tls ${millis(connectedAt, handshakeAt)}ms · " +
                describe(tls.session)
            tls.close()
            attempt(kind, ip, ip, true, detail, null, start)
        } catch (e: Exception) {
            runCatching { raw.close() }
            failed(kind, ip, ip, e, start)
        }
    }

    private fun failed(kind: ProbeKind, target: String, remote: String?, e: Exception, start: Long): ProbeAttempt =
        attempt(kind, target, remote, false, DialDescriber.technical(e), DialDescriber.describe(e).text, start)

    private fun attempt(
        kind: ProbeKind,
        target: String,
        remote: String?,
        ok: Boolean,
        detail: String,
        error: String?,
        start: Long,
    ) = ProbeAttempt(0, kind, target, remote, ok, detail, error, millis(start, System.nanoTime()))

    private fun millis(from: Long, to: Long) = (to - from) / NANOS_PER_MILLI

    private companion object {
        const val TIMEOUT_MS = 10_000
        const val HTTPS_PORT = 443
        const val NANOS_PER_MILLI = 1_000_000L
    }
}

internal const val TLS12 = "TLSv1.2"

internal fun describe(session: SSLSession): String =
    "TLS ${DialDescriber.tlsVersion(session.protocol)} · ${session.cipherSuite}"

/** Notes which address the platform connected to and what the handshake settled on. */
internal class RecordingSocketFactory(private val delegate: SSLSocketFactory, private val tls12: Boolean) :
    SSLSocketFactory() {

    @Volatile var remoteIp: String? = null
        private set

    @Volatile private var last: SSLSocket? = null

    fun negotiated(): String = last?.let { describe(it.session) } ?: "no TLS session"

    override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites

    override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites

    override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket {
        remoteIp = s.inetAddress?.hostAddress
        return track(delegate.createSocket(s, host, port, autoClose))
    }

    override fun createSocket(host: String, port: Int): Socket = track(delegate.createSocket(host, port))

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        track(delegate.createSocket(host, port, localHost, localPort))

    override fun createSocket(host: InetAddress, port: Int): Socket = track(delegate.createSocket(host, port))

    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
        track(delegate.createSocket(address, port, localAddress, localPort))

    private fun track(socket: Socket): Socket {
        if (socket is SSLSocket) {
            if (tls12) socket.enabledProtocols = arrayOf(TLS12)
            last = socket
        }
        return socket
    }
}
