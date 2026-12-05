package dev.bugeye.network

import dev.bugeye.network.HttpExchange.BodyCapture
import org.json.JSONArray
import org.json.JSONObject

/** Number of characters shown per page when a body is too long to render in one pass. */
const val BODY_PAGE_SIZE = 4_000

/**
 * Pretty-prints [raw] when it is JSON, otherwise returns null so the caller can fall back to the
 * original text. Response bodies are frequently not JSON (HTML error pages, plain text), so a
 * failure here is an expected outcome rather than a problem.
 */
fun formatJsonOrNull(raw: String): String? {
    val trimmed = raw.trim()
    return runCatching {
        when (trimmed.firstOrNull()) {
            '{' -> JSONObject(trimmed).toString(2)
            '[' -> JSONArray(trimmed).toString(2)
            else -> null
        }
    }.getOrNull()
}

/** Text of a body capture, or null when there is nothing to show. */
fun BodyCapture.textOrNull(): String? = (this as? BodyCapture.Captured)?.content

/**
 * Builds a runnable cURL command for this call.
 *
 * Headers are emitted verbatim, so the command reproduces the request exactly — including its
 * Authorization token. That is the point of the feature, and also why it must never leave a
 * developer's machine.
 */
fun HttpExchange.toCurlCommand(): String = buildString {
    append("curl -X ").append(method)
    requestHeaders.forEach { (name, value) ->
        append(" \\\n  -H ").append(shellQuote("$name: $value"))
    }
    requestBody.textOrNull()?.let { body ->
        append(" \\\n  --data-raw ").append(shellQuote(body))
    }
    append(" \\\n  ").append(shellQuote(url))
}

/**
 * Wraps [value] in single quotes for POSIX shells. A literal single quote cannot be escaped inside
 * a single-quoted string, so it is closed, escaped, and reopened — the standard `'\''` dance.
 */
private fun shellQuote(value: String): String =
    "'" + value.replace("'", "'\\''") + "'"

/** Splits [text] into fixed-size pages, preserving order. Always returns at least one page. */
fun paginate(text: String, pageSize: Int = BODY_PAGE_SIZE): List<String> =
    if (text.length <= pageSize) listOf(text) else text.chunked(pageSize)

/**
 * Upper bound on in-body search hits. A one-character query against a 1 MB body would otherwise
 * produce hundreds of thousands of offsets, and nobody steps through more than a few dozen.
 */
const val MAX_BODY_MATCHES = 500

/**
 * Start offsets of every non-overlapping, case-insensitive occurrence of [needle] in [text],
 * capped at [MAX_BODY_MATCHES].
 */
fun findOccurrences(text: String, needle: String): List<Int> {
    if (needle.isEmpty()) return emptyList()
    val offsets = mutableListOf<Int>()
    var from = text.indexOf(needle, startIndex = 0, ignoreCase = true)
    while (from >= 0 && offsets.size < MAX_BODY_MATCHES) {
        offsets += from
        from = text.indexOf(needle, startIndex = from + needle.length, ignoreCase = true)
    }
    return offsets
}

/** Case-insensitive match across the fields a developer is likely to search by. */
fun HttpExchange.matchesQuery(query: String): Boolean {
    if (query.isBlank()) return true
    val needle = query.trim()
    return url.contains(needle, ignoreCase = true) ||
        method.contains(needle, ignoreCase = true) ||
        host.contains(needle, ignoreCase = true) ||
        (responseCode?.toString() == needle)
}
