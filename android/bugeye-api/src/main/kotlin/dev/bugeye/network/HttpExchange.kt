package dev.bugeye.network

import dev.bugeye.BugeyeInternalApi
import dev.bugeye.network.HttpExchange.BodyCapture

/**
 * One captured HTTP call, kept as plain data so it can be stored and displayed without
 * holding on to any networking types.
 */
@BugeyeInternalApi
public data class HttpExchange(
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
    /** True for a call that threw or came back with a 4xx or 5xx status. */
    public val isFailure: Boolean get() = error != null || (responseCode ?: 0) >= 400

    /**
     * What was kept of a body. Text is kept up to a size cap; everything else is described by its
     * size only.
     */
    @BugeyeInternalApi
    public sealed interface BodyCapture {
        /** The call had no body. */
        @BugeyeInternalApi
        public data object Absent : BodyCapture

        /** The response is still being read by the app; replaced once it finishes. */
        @BugeyeInternalApi
        public data object Pending : BodyCapture

        /** The whole text body. */
        @BugeyeInternalApi
        public data class Captured(val content: String, val byteCount: Long) : BodyCapture

        /** Text longer than the cap: [content] is the first part, [byteCount] the full size read. */
        @BugeyeInternalApi
        public data class Truncated(val content: String, val byteCount: Long) : BodyCapture

        /** The body was closed before its end: [content] and [byteCount] cover what was read. */
        @BugeyeInternalApi
        public data class Incomplete(val content: String, val byteCount: Long) : BodyCapture

        /** A non-text body; only its size is known. */
        @BugeyeInternalApi
        public data class Binary(val byteCount: Long) : BodyCapture

        /** The body exceeded the capture limit and was not kept. */
        @BugeyeInternalApi
        public data class TooLarge(val byteCount: Long) : BodyCapture
        /** The body could not be read, for the given [reason]. */
        @BugeyeInternalApi
        public data class NotReadable(val reason: String) : BodyCapture
    }
}
