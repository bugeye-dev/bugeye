package dev.bugeye.runtime.network

import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture
import dev.bugeye.runtime.persist.SpecJson
import dev.bugeye.runtime.privacy.Redactor
import org.json.JSONArray
import org.json.JSONObject

internal fun BodyCapture.textOrNull(): String? = when (this) {
    is BodyCapture.Captured -> content
    is BodyCapture.Truncated -> content
    is BodyCapture.Incomplete -> content
    else -> null
}

internal fun HttpExchange.toCurlCommand(masked: Boolean = true): String {
    val exchange = if (masked) Redactor.mask(this) else this
    val body = (exchange.requestBody as? BodyCapture.Captured)?.content
    // A masked body changes length, so a recorded Content-Length would hang the replay.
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

/** A single quote can't be escaped inside single quotes, so close, escape and reopen. */
private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

internal fun HttpExchange.matchesQuery(query: String): Boolean {
    if (query.isBlank()) return true
    val needle = query.trim()
    return url.contains(needle, ignoreCase = true) ||
        method.contains(needle, ignoreCase = true) ||
        host.contains(needle, ignoreCase = true) ||
        (responseCode?.toString() == needle)
}
