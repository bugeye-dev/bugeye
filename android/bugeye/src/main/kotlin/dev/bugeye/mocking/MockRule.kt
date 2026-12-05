package dev.bugeye.mocking

/**
 * A persisted rule that intercepts matching calls and serves a canned result instead of hitting
 * the network.
 */
data class MockRule(
    val id: String,
    val label: String,
    val enabled: Boolean,
    /** HTTP method to match, or null for any. */
    val method: String?,
    val matchType: MatchType,
    /** Substring or regex, depending on [matchType], evaluated against the full URL. */
    val pattern: String,
    val responseCode: Int,
    val responseBody: String,
    val contentType: String,
    /** Artificial latency applied before responding. Useful for exercising loading states. */
    val delayMillis: Long,
    /** When set, the call fails with this message instead of returning [responseCode]. */
    val failWithError: String?,
) {
    enum class MatchType { CONTAINS, REGEX }

    /** Compiled once per rule; null when [pattern] is not a valid regex. */
    private val compiledRegex: Regex? by lazy {
        runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull()
    }

    fun matches(requestMethod: String, url: String): Boolean {
        if (!enabled) return false
        if (method != null && !method.equals(requestMethod, ignoreCase = true)) return false
        if (pattern.isBlank()) return false
        return when (matchType) {
            MatchType.CONTAINS -> url.contains(pattern, ignoreCase = true)
            // An invalid regex must not break real traffic; treat it as "no match".
            MatchType.REGEX -> compiledRegex?.containsMatchIn(url) ?: false
        }
    }

    companion object {
        const val DEFAULT_CONTENT_TYPE = "application/json"
    }
}

/** What the capture interceptor should do in place of a real network call. */
sealed interface MockOutcome {
    val delayMillis: Long

    data class Respond(
        val code: Int,
        val body: String,
        val contentType: String,
        override val delayMillis: Long,
    ) : MockOutcome

    data class Fail(
        val message: String,
        override val delayMillis: Long,
    ) : MockOutcome
}
