package dev.bugeye.network

import dev.bugeye.BugeyeInternalApi
import dev.bugeye.mocking.MockAction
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
    /** Name and value pairs in wire order; a name may repeat (`Set-Cookie`). */
    val requestHeaders: List<Pair<String, String>>,
    val requestBody: BodyCapture,
    val responseCode: Int?,
    val responseMessage: String?,
    val responseHeaders: List<Pair<String, String>>,
    val responseBody: BodyCapture,
    /** Total time: until the response body finished or failed, or until the headers while it is still being read. */
    val durationMillis: Long,
    /** Set when the call threw instead of returning a response. */
    val error: String? = null,
    /** Time until the response headers arrived. */
    val timeToHeadersMillis: Long = durationMillis,
    /** Set when a mock rule applied to this call, whatever the rule did (a passthrough included). */
    val mock: MockRecord? = null,
    /** True for an intermediate redirect response, recorded as a row of its own. */
    val redirectHop: Boolean = false,
    /**
     * Where the call stands. Set by whoever records it: [State.IN_FLIGHT] while the response body is
     * still being read (even once the headers are in), [State.COMPLETED] when it ended or the app
     * closed it, [State.FAILED] when the call threw or the body failed mid-stream.
     */
    val state: State = if (error != null) State.FAILED else State.COMPLETED,
) {
    /** The lifecycle of a call, as the spec's exchange `state`. */
    @BugeyeInternalApi
    public enum class State(public val specName: String) {
        IN_FLIGHT("inFlight"),
        COMPLETED("completed"),
        FAILED("failed"),
    }

    /** The mock rule that applied to a call, as the spec's exchange `mock`. */
    @BugeyeInternalApi
    public data class MockRecord(
        val ruleId: String,
        val ruleName: String,
        val action: MockAction,
        val delayMillis: Long,
    )

    /** True when a mock rule applied to this call. */
    public val isMocked: Boolean get() = mock != null

    /** First value of the request header [name], ignoring case. */
    public fun requestHeader(name: String): String? =
        requestHeaders.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second

    /** First value of the response header [name], ignoring case. */
    public fun responseHeader(name: String): String? =
        responseHeaders.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second

    /** True for a call that threw or came back with a 4xx or 5xx status. */
    public val isFailure: Boolean get() = error != null || (responseCode ?: 0) >= 400

    /**
     * What was kept of a body. Text is kept up to a size cap, and binary as base64 up to the same cap;
     * everything else is described by its size only.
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

        /**
         * A non-text body. [base64] holds its bytes when they were kept (up to 1 MiB); null when it
         * was larger, in which case only the size is known. [reason] is set when the bytes are in a
         * content encoding that was not undone (`encoded: br`); [base64] then holds the encoded bytes.
         */
        @BugeyeInternalApi
        public data class Binary(val byteCount: Long, val base64: String? = null, val reason: String? = null) : BodyCapture

        /** The body exceeded the capture limit and was not kept. */
        @BugeyeInternalApi
        public data class TooLarge(val byteCount: Long) : BodyCapture
        /** The body could not be read, for the given [reason]. */
        @BugeyeInternalApi
        public data class NotReadable(val reason: String) : BodyCapture
    }
}
