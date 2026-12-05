package dev.bugeye.okhttp

import dev.bugeye.mocking.FailKind
import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

internal object MockFailures {

    fun exception(kind: FailKind, message: String?): IOException = when (kind) {
        FailKind.TIMEOUT -> SocketTimeoutException(message ?: "timeout")
        FailKind.OFFLINE -> ConnectException(message ?: "Network is unreachable")
        FailKind.CONNECTION_LOST -> SocketException(message ?: "Connection reset")
        FailKind.CANNOT_CONNECT -> ConnectException(message ?: "Failed to connect")
        FailKind.DNS_FAILURE -> UnknownHostException(message ?: "Unable to resolve host")
        FailKind.TLS -> SSLHandshakeException(message ?: "Handshake failed")
        FailKind.CANCELLED -> IOException(message ?: "Canceled")
        FailKind.CUSTOM -> IOException(message.orEmpty())
    }
}
