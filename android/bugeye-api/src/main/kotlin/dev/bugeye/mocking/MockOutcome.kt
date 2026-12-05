package dev.bugeye.mocking

import dev.bugeye.BugeyeInternalApi

/** What an integration should do in place of, or before, a real network call. */
@BugeyeInternalApi
public sealed interface MockOutcome {
    /** Artificial latency to apply first, whatever the outcome. */
    public val delayMillis: Long

    /** Id of the rule that produced this outcome (the spec's `mock.ruleId`); filled in by the rule book. */
    public val ruleId: String

    /** Name of that rule at the time it matched; may be empty. */
    public val ruleName: String

    /** What the rule does, by the spec's `mock.action`. */
    public val action: MockAction

    /**
     * Serve a canned response. Only [headers] are sent: there is no implicit `Content-Type`.
     * [bodyBase64] holds the body bytes, base64 encoded, whatever the rule's own encoding was.
     */
    @BugeyeInternalApi
    public data class Respond(
        val code: Int,
        val headers: List<Pair<String, String>>,
        val bodyBase64: String,
        override val delayMillis: Long,
        override val ruleId: String = "",
        override val ruleName: String = "",
    ) : MockOutcome {
        override val action: MockAction get() = MockAction.RESPOND
    }

    /** Fail the call with the I/O error [kind] stands for; [message], when given, overrides its text. */
    @BugeyeInternalApi
    public data class Fail(
        val kind: FailKind,
        val message: String?,
        override val delayMillis: Long,
        override val ruleId: String = "",
        override val ruleName: String = "",
    ) : MockOutcome {
        override val action: MockAction get() = MockAction.FAIL
    }

    /** Send the request on the network as usual, after [delayMillis]. */
    @BugeyeInternalApi
    public data class Passthrough(
        override val delayMillis: Long,
        override val ruleId: String = "",
        override val ruleName: String = "",
    ) : MockOutcome {
        override val action: MockAction get() = MockAction.PASSTHROUGH
    }
}

/** The action a rule applied, by the data spec's `mock.action` names. */
@BugeyeInternalApi
public enum class MockAction(public val specName: String) {
    RESPOND("respond"),
    FAIL("fail"),
    PASSTHROUGH("passthrough"),
}

/** The failures a mock rule can produce, by the data spec's `fail.error` names. */
@BugeyeInternalApi
public enum class FailKind(public val specName: String) {
    TIMEOUT("timeout"),
    OFFLINE("offline"),
    CONNECTION_LOST("connectionLost"),
    CANNOT_CONNECT("cannotConnect"),
    DNS_FAILURE("dnsFailure"),
    TLS("tls"),
    CANCELLED("cancelled"),
    CUSTOM("custom");

    @BugeyeInternalApi
    public companion object {
        /** The kind with spec name [name], or null. */
        public fun fromSpecName(name: String): FailKind? = entries.firstOrNull { it.specName == name }
    }
}
