package dev.bugeye.network

import dev.bugeye.BugeyeInternalApi
import dev.bugeye.mocking.MockAction
import dev.bugeye.network.HttpExchange.BodyCapture

/** One captured HTTP call, as plain data with no networking types. */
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
    /** Total time until the body finished or failed, or until the headers while still reading. */
    val durationMillis: Long,
    /** Set when the call threw instead of returning a response. */
    val error: String? = null,
    /** Time until the response headers arrived. */
    val timeToHeadersMillis: Long = durationMillis,
    /** Set when a mock rule applied to this call, whatever the rule did (a passthrough included). */
    val mock: MockRecord? = null,
    /** True for an intermediate redirect response, recorded as a row of its own. */
    val redirectHop: Boolean = false,
    /** Where the call stands. IN_FLIGHT while the body is being read, even once headers are in. */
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

    /** What was kept of a body, up to a size cap. Past it only the size is known. */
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
         * A non-text body. [base64] is null when it was over 1 MiB.
         * With a [reason] such as `encoded: br`, [base64] holds the undecoded bytes.
         */
        @BugeyeInternalApi
        public data class Binary(val byteCount: Long, val base64: String? = null, val reason: String? = null) :
            BodyCapture

        /** The body exceeded the capture limit and was not kept. */
        @BugeyeInternalApi
        public data class TooLarge(val byteCount: Long) : BodyCapture

        /** The body could not be read, for the given [reason]. */
        @BugeyeInternalApi
        public data class NotReadable(val reason: String) : BodyCapture
    }
}
