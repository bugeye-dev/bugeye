package dev.bugeye.runtime.privacy

import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture
import java.net.URLDecoder
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Masks secrets in anything that leaves the tools: copied, shared or exported text.
 *
 * The sensitive names are the same on every platform: headers match exactly, keys match as a
 * case-insensitive substring.
 */
internal object Redactor {

    const val MASK = "••••"

    /** Bodies larger than this are never parsed for masking. */
    const val MAX_PARSED_BODY_CHARS = 1_048_576

    private val sensitiveHeaders = setOf(
        "authorization",
        "proxy-authorization",
        "cookie",
        "set-cookie",
        "x-api-key",
        "x-auth-token",
    )

    private val sensitiveKeyFragments = listOf(
        "token",
        "password",
        "passwd",
        "secret",
        "otp",
        "apikey",
        "api_key",
        "auth",
        "session",
        "cookie",
        "credential",
    )

    fun isSensitiveHeader(name: String): Boolean = name.lowercase() in sensitiveHeaders

    fun isSensitiveKey(key: String): Boolean {
        val lower = key.lowercase()
        return sensitiveKeyFragments.any { it in lower }
    }

    fun maskHeaders(headers: Map<String, String>): Map<String, String> =
        headers.mapValues { (name, value) -> if (isSensitiveHeader(name)) MASK else value }

    /** Masks the value of every sensitive query parameter in [url]; the fragment is left alone. */
    fun maskUrl(url: String): String {
        val queryStart = url.indexOf('?')
        if (queryStart < 0) return url
        val fragmentStart = url.indexOf('#', queryStart).let { if (it < 0) url.length else it }
        val masked = maskQuery(url.substring(queryStart + 1, fragmentStart))
        return url.substring(0, queryStart + 1) + masked + url.substring(fragmentStart)
    }

    /** Masks sensitive values in a `a=b&c=d` string, as found in a query or a form body. */
    fun maskQuery(query: String): String = query.split('&').joinToString("&") { pair ->
        val separator = pair.indexOf('=')
        if (separator < 0) {
            pair
        } else {
            val key = pair.substring(0, separator)
            if (isSensitiveKey(decode(key))) "$key=$MASK" else pair
        }
    }

    /**
     * Masks the value of every sensitive key in a JSON document, at any depth. Returns [body]
     * untouched when it is not JSON, is over [MAX_PARSED_BODY_CHARS], or holds nothing sensitive.
     */
    fun maskJson(body: String): String = maskJsonOrNull(body) ?: body

    /** Like [maskJson], but null when [body] is not parseable JSON within the size limit. */
    fun maskJsonOrNull(body: String): String? {
        if (body.length > MAX_PARSED_BODY_CHARS) return null
        val trimmed = body.trim()
        val root: Any = try {
            when (trimmed.firstOrNull()) {
                '{' -> JSONObject(trimmed)
                '[' -> JSONArray(trimmed)
                else -> return null
            }
        } catch (_: JSONException) {
            return null
        }
        return if (maskTree(root)) root.toString() else body
    }

    private fun maskTree(node: Any?): Boolean {
        var changed = false
        when (node) {
            is JSONObject -> node.keys().asSequence().toList().forEach { key ->
                if (isSensitiveKey(key)) {
                    node.put(key, MASK)
                    changed = true
                } else if (maskTree(node.opt(key))) {
                    changed = true
                }
            }

            is JSONArray -> for (i in 0 until node.length()) {
                if (maskTree(node.opt(i))) changed = true
            }
        }
        return changed
    }

    /** [exchange] with sensitive headers, URL parameters and JSON or form body keys masked. */
    fun mask(exchange: HttpExchange): HttpExchange = exchange.copy(
        url = maskUrl(exchange.url),
        requestHeaders = maskHeaders(exchange.requestHeaders),
        requestBody = maskBody(exchange.requestBody, exchange.requestHeaders),
        responseHeaders = maskHeaders(exchange.responseHeaders),
        responseBody = maskBody(exchange.responseBody, exchange.responseHeaders),
    )

    private fun maskBody(body: BodyCapture, headers: Map<String, String>): BodyCapture {
        if (body !is BodyCapture.Captured) return body
        val contentType = headers.entries
            .firstOrNull { it.key.equals("content-type", ignoreCase = true) }?.value.orEmpty()
        val masked = if ("x-www-form-urlencoded" in contentType.lowercase()) {
            maskQuery(body.content)
        } else {
            maskJson(body.content)
        }
        return body.copy(content = masked)
    }

    private fun decode(value: String): String =
        try {
            URLDecoder.decode(value, "UTF-8")
        } catch (_: IllegalArgumentException) {
            value
        }
}
