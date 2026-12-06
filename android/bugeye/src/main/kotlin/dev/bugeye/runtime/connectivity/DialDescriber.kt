package dev.bugeye.runtime.connectivity

import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateNotYetValidException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

internal enum class FailureKind { DNS, TIMEOUT, REFUSED, UNREACHABLE, RESET, EXPIRED, UNTRUSTED, HOSTNAME, PROTOCOL, HANDSHAKE, OTHER }

internal class Failure(val kind: FailureKind, val text: String)

/** Turns a network exception into one plain sentence, naming the stage that failed. */
internal object DialDescriber {

    fun describe(error: Throwable): Failure {
        val chain = generateSequence(error) { it.cause?.takeIf { cause -> cause !== it } }.take(8).toList()
        val message = chain.mapNotNull { it.message }.joinToString(" | ").lowercase()
        return when {
            chain.any { it is UnknownHostException } ->
                Failure(FailureKind.DNS, "The host name could not be looked up. DNS did not give an address.")

            chain.any { it is CertificateExpiredException } || ("expired" in message && isCertificate(chain)) ->
                Failure(FailureKind.EXPIRED, "The server's certificate has expired.")

            chain.any { it is CertificateNotYetValidException } ->
                Failure(FailureKind.EXPIRED, "The server's certificate is not valid yet. Check this device's clock.")

            chain.any { it is SSLPeerUnverifiedException } || ("hostname" in message && "not verified" in message) ->
                Failure(FailureKind.HOSTNAME, "The certificate belongs to a different host name.")

            chain.any { it is CertPathValidatorException } || "trust anchor" in message ->
                Failure(FailureKind.UNTRUSTED, "The certificate is not trusted by this device.")

            chain.any { it is SocketTimeoutException } -> timeout(message)

            chain.any { it is NoRouteToHostException } || "unreachable" in message || "no route" in message ->
                Failure(FailureKind.UNREACHABLE, "This network has no route to the server.")

            chain.any { it is ConnectException } && "refused" in message ->
                Failure(FailureKind.REFUSED, "The server refused the connection.")

            chain.any { it is ConnectException } ->
                Failure(FailureKind.UNREACHABLE, "A connection to the server could not be opened.")

            "protocol version" in message || "unsupported protocol" in message || "no protocols" in message ->
                Failure(FailureKind.PROTOCOL, "The server and this device share no secure protocol version.")

            isReset(message) -> reset(chain)

            chain.any { it is SSLHandshakeException } || chain.any { it is SSLException } ->
                Failure(FailureKind.HANDSHAKE, "The secure handshake failed.")

            else -> Failure(FailureKind.OTHER, "The request failed: ${error.message ?: error.javaClass.simpleName}.")
        }
    }

    /** The exception behind the sentence, for the line shown under it. */
    fun technical(error: Throwable): String = "${error.javaClass.simpleName}: ${error.message ?: "no message"}"

    /** "TLSv1.3" becomes "1.3"; anything else passes through. */
    fun tlsVersion(protocol: String): String = protocol.removePrefix("TLSv").removePrefix("TLS ")

    private fun timeout(message: String): Failure = if ("connect" in message) {
        Failure(FailureKind.TIMEOUT, "Connecting took too long and was given up.")
    } else {
        Failure(FailureKind.TIMEOUT, "The server connected but did not answer in time.")
    }

    private fun isReset(message: String) = "reset" in message || "broken pipe" in message ||
        "connection closed" in message || "unexpected end of stream" in message || "eof" in message

    private fun reset(chain: List<Throwable>): Failure =
        if (chain.any { it is SSLException }) {
            Failure(FailureKind.RESET, "The connection was cut during the secure handshake, often by a firewall or proxy.")
        } else {
            Failure(FailureKind.RESET, "The connection was cut by the other side.")
        }

    private fun isCertificate(chain: List<Throwable>) = chain.any {
        it is java.security.cert.CertificateException || it is CertPathValidatorException || it is SSLException
    }
}
