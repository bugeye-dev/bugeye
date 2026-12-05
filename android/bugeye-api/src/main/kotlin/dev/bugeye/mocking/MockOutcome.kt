package dev.bugeye.mocking

import dev.bugeye.BugeyeInternalApi

/** What an integration should do in place of a real network call. */
@BugeyeInternalApi
public sealed interface MockOutcome {
    /** Artificial latency to apply before responding. */
    public val delayMillis: Long

    /** Serve a canned response. */
    @BugeyeInternalApi
    public data class Respond(
        val code: Int,
        val body: String,
        val contentType: String,
        override val delayMillis: Long,
    ) : MockOutcome

    /** Fail the call with an I/O error carrying [message]. */
    @BugeyeInternalApi
    public data class Fail(
        val message: String,
        override val delayMillis: Long,
    ) : MockOutcome
}
