package dev.bugeye.network

import dev.bugeye.network.HttpExchange.BodyCapture

/**
 * One captured HTTP call, kept as plain data so it can be stored and displayed without
 * holding on to any networking types.
 */
data class HttpExchange(
    val id: Long,
    val startedAtMillis: Long,
    val method: String,
    val url: String,
    val host: String,
    val path: String,
    val requestHeaders: Map<String, String>,
    val requestBody: BodyCapture,
    val responseCode: Int?,
    val responseMessage: String?,
    val responseHeaders: Map<String, String>,
    val responseBody: BodyCapture,
    val durationMillis: Long,
    /** Set when the call threw instead of returning a response. */
    val error: String? = null,
    /** True when this response was served by a mock rule rather than the network. */
    val mocked: Boolean = false,
) {
    val isFailure: Boolean get() = error != null || (responseCode ?: 0) >= 400

    /**
     * A body is only captured when it is small enough to buffer safely. Large uploads stream
     * straight through untouched.
     */
    sealed interface BodyCapture {
        data object Absent : BodyCapture
        data class Captured(val content: String, val byteCount: Long) : BodyCapture
        data class TooLarge(val byteCount: Long) : BodyCapture
        data class NotReadable(val reason: String) : BodyCapture
    }
}
