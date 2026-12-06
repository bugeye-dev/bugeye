package dev.bugeye.runtime.connectivity

internal enum class ProbeKind(val label: String, val short: String) {
    APP("HTTPS request, default TLS", "APP"),
    APP_TLS12("HTTPS request, TLS 1.2 cap", "APP1.2"),
    IP("Direct to IP, default TLS", "IP"),
    IP_TLS12("Direct to IP, TLS 1.2", "IP1.2"),
}

internal data class ProbeAttempt(
    val index: Int,
    val kind: ProbeKind,
    val target: String,
    val remoteIp: String?,
    val ok: Boolean,
    val detail: String,
    val error: String?,
    val millis: Long,
)

internal data class ProbeState(
    val host: String = "",
    val running: Boolean = false,
    val status: String = "Idle",
    val resolvedIps: List<String> = emptyList(),
    val attempts: List<ProbeAttempt> = emptyList(),
    val startedAtMillis: Long = 0L,
)

/** What a probe can do, split out so the runner can be tested without a network. */
internal interface Dialer {
    /** Every address for [host], in resolver order. Throws when the name does not resolve. */
    fun resolve(host: String): List<String>

    /** One HTTPS request through the platform stack, the way the app itself would connect. */
    fun dialApp(host: String, tls12: Boolean): ProbeAttempt

    /** One TLS handshake straight to [ip], presenting [host] as the name. */
    fun dialIp(ip: String, host: String, tls12: Boolean): ProbeAttempt
}

internal object ProbeTarget {
    /** Accepts a bare host, a host with a path, or a full URL. */
    fun hostFrom(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val afterScheme = trimmed.substringAfter("://", trimmed)
        val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val host = authority.substringAfterLast('@').substringBefore(':').lowercase()
        if (trimmed.contains("://")) return host.ifEmpty { null }
        return host.takeIf { it.contains('.') }
    }
}
