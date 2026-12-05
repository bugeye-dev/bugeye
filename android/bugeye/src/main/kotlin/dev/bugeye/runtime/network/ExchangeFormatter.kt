package dev.bugeye.runtime.network

import dev.bugeye.network.HttpExchange.BodyCapture
import dev.bugeye.runtime.privacy.Redactor
import org.json.JSONArray
import org.json.JSONObject
import dev.bugeye.network.HttpExchange

internal const val BODY_PAGE_SIZE = 4_000

/** Returns null for non-JSON; HTML error pages and plain text are expected here. */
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

internal fun BodyCapture.textOrNull(): String? = when (this) {
    is BodyCapture.Captured -> content
    is BodyCapture.Truncated -> content
    is BodyCapture.Incomplete -> content
    else -> null
}

internal fun HttpExchange.toCurlCommand(masked: Boolean = true): String {
    val exchange = if (masked) Redactor.mask(this) else this
    val body = (exchange.requestBody as? BodyCapture.Captured)?.content
    // A masked body changes length, so the recorded Content-Length would hang or fail the replay.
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

/** A single quote can't be escaped inside single quotes, so close, escape and reopen ('\''). */
private fun shellQuote(value: String): String =
    "'" + value.replace("'", "'\\''") + "'"

internal fun paginate(text: String, pageSize: Int = BODY_PAGE_SIZE): List<String> =
    if (text.length <= pageSize) listOf(text) else text.chunked(pageSize)

/** A one-character query on a 1 MB body would otherwise yield hundreds of thousands of offsets. */
internal const val MAX_BODY_MATCHES = 500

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

internal fun HttpExchange.matchesQuery(query: String): Boolean {
    if (query.isBlank()) return true
    val needle = query.trim()
    return url.contains(needle, ignoreCase = true) ||
        method.contains(needle, ignoreCase = true) ||
        host.contains(needle, ignoreCase = true) ||
        (responseCode?.toString() == needle)
}
