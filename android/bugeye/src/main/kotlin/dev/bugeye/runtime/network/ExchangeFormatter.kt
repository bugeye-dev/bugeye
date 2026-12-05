package dev.bugeye.runtime.network

import dev.bugeye.network.HttpExchange.BodyCapture
import dev.bugeye.runtime.privacy.Redactor
import org.json.JSONArray
import org.json.JSONObject
import dev.bugeye.network.HttpExchange

/** Number of characters shown per page when a body is too long to render in one pass. */
internal const val BODY_PAGE_SIZE = 4_000

/**
 * Pretty-prints [raw] when it is JSON, otherwise returns null so the caller can fall back to the
 * original text. Response bodies are frequently not JSON (HTML error pages, plain text), so a
 * failure here is an expected outcome rather than a problem.
 */
internal fun formatJsonOrNull(raw: String): String? {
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
internal fun BodyCapture.textOrNull(): String? = when (this) {
    is BodyCapture.Captured -> content
    is BodyCapture.Truncated -> content
    is BodyCapture.Incomplete -> content
    else -> null
}

/**
 * Builds a cURL command for this call. With [masked] (the default) secrets in headers, query
 * parameters and JSON, form or text bodies are replaced by a mask; pass `false` to reproduce the
 * request exactly, tokens included. A repeated header is repeated as `-H`.
 */
internal fun HttpExchange.toCurlCommand(masked: Boolean = true): String {
    val exchange = if (masked) Redactor.mask(this) else this
    val body = (exchange.requestBody as? BodyCapture.Captured)?.content
    // A masked body has another length than the one sent, so the recorded Content-Length would
    // make the replayed request hang or fail.
    val bodyChanged = body != (requestBody as? BodyCapture.Captured)?.content
    return buildString {
        append("curl -X ").append(exchange.method)
        exchange.requestHeaders.forEach { (name, value) ->
            if (bodyChanged && name.equals("Content-Length", ignoreCase = true)) return@forEach
            append(" \\\n  -H ").append(shellQuote("$name: $value"))
        }
        body?.let { append(" \\\n  --data-raw ").append(shellQuote(it)) }
        append(" \\\n  ").append(shellQuote(exchange.url))
    }
}

/**
 * Wraps [value] in single quotes for POSIX shells. A literal single quote cannot be escaped inside
 * a single-quoted string, so it is closed, escaped, and reopened — the standard `'\''` dance.
 */
private fun shellQuote(value: String): String =
    "'" + value.replace("'", "'\\''") + "'"

/** Splits [text] into fixed-size pages, preserving order. Always returns at least one page. */
internal fun paginate(text: String, pageSize: Int = BODY_PAGE_SIZE): List<String> =
    if (text.length <= pageSize) listOf(text) else text.chunked(pageSize)

/**
 * Upper bound on in-body search hits. A one-character query against a 1 MB body would otherwise
 * produce hundreds of thousands of offsets, and nobody steps through more than a few dozen.
 */
internal const val MAX_BODY_MATCHES = 500

/**
 * Start offsets of every non-overlapping, case-insensitive occurrence of [needle] in [text],
 * capped at [MAX_BODY_MATCHES].
 */
internal fun findOccurrences(text: String, needle: String): List<Int> {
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
internal fun HttpExchange.matchesQuery(query: String): Boolean {
    if (query.isBlank()) return true
    val needle = query.trim()
    return url.contains(needle, ignoreCase = true) ||
        method.contains(needle, ignoreCase = true) ||
        host.contains(needle, ignoreCase = true) ||
        (responseCode?.toString() == needle)
}
