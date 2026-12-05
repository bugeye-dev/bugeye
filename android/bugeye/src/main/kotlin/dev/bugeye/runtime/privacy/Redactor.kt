package dev.bugeye.runtime.privacy

import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture
import java.net.URLDecoder
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * The single place that decides what counts as a secret, and how it is hidden.
 *
 * Every function is pure. One name rule serves header names, query and fragment parameters, JSON
 * keys, form keys and localStorage keys. The iOS build implements the same rule and both are
 * checked against the shared vectors in `spec/fixtures/redaction`.
 */
internal object Redactor {

    const val MASK = "••••"

    /** Bodies larger than this are never parsed for masking (1 MiB). */
    const val MAX_PARSED_BODY_CHARS = 1_048_576

    /** Words that look like `auth` but are not secrets. Dropped before matching. */
    private val exceptionWords = setOf("author", "authors", "authored", "authority")

    /** Words that mark a name as sensitive only when they stand alone (`cardPin`, but not `sidebar`). */
    private val exactWords = setOf("otp", "pin", "cvv", "pwd", "ssn", "sid", "jwt")

    /** Fragments that mark a name as sensitive wherever they occur in the joined words. */
    private val fragments = listOf(
        "token", "password", "passwd", "secret", "apikey", "auth", "session", "sessid", "cookie",
        "credential", "signature", "privatekey",
    )

    // region Names

    /**
     * Lowercased words of [name]: split on every non-alphanumeric character and on lower-to-upper
     * camelCase boundaries (`cardPin` gives `card`, `pin`).
     */
    fun wordsOf(name: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var previous: Char? = null
        for (character in name) {
            if (!character.isLetterOrDigit()) {
                if (current.isNotEmpty()) result += current.toString()
                current.clear()
                previous = null
                continue
            }
            if (previous != null && previous.isLowerCase() && character.isUpperCase()) {
                result += current.toString()
                current.clear()
            }
            current.append(character)
            previous = character
        }
        if (current.isNotEmpty()) result += current.toString()
        return result.map { it.lowercase() }
    }

    fun isSensitiveName(name: String): Boolean {
        val kept = wordsOf(name).filter { it !in exceptionWords }
        if (kept.any { it in exactWords }) return true
        val joined = kept.joinToString("")
        return fragments.any { it in joined }
    }

    /** Same headers, in the same order, with the value of every sensitive one replaced by the mask. */
    fun maskHeaders(headers: List<Pair<String, String>>): List<Pair<String, String>> =
        headers.map { (name, value) -> name to if (isSensitiveName(name)) MASK else value }

    // endregion

    // region URLs

    /**
     * Hides the userinfo password, sensitive query values and sensitive values in a `a=b&c=d`
     * fragment. Every other character stays exactly as it was (no re-encoding, no reordering).
     */
    fun maskUrl(url: String): String {
        val hash = url.indexOf('#')
        val beforeFragment = if (hash < 0) url else url.substring(0, hash)
        val fragment = if (hash < 0) null else url.substring(hash + 1)
        val question = beforeFragment.indexOf('?')
        val locator = if (question < 0) beforeFragment else beforeFragment.substring(0, question)
        val query = if (question < 0) null else beforeFragment.substring(question + 1)

        return buildString {
            append(maskUserinfo(locator))
            if (query != null) append('?').append(maskPairs(query))
            if (fragment != null) {
                append('#').append(if ('=' in fragment) maskPairs(fragment) else fragment)
            }
        }
    }

    /** `https://user:pass@host` becomes `https://user:••••@host`. */
    private fun maskUserinfo(locator: String): String {
        val scheme = locator.indexOf("://")
        if (scheme < 0) return locator
        val authorityStart = scheme + 3
        val slash = locator.indexOf('/', authorityStart)
        val authorityEnd = if (slash < 0) locator.length else slash
        val at = locator.lastIndexOf('@', authorityEnd - 1)
        if (at < authorityStart) return locator
        val colon = locator.indexOf(':', authorityStart)
        if (colon < 0 || colon > at) return locator
        return locator.substring(0, colon + 1) + MASK + locator.substring(at)
    }

    /**
     * Masks the value of every `name=value` pair whose name is sensitive. Pairs without `=` and
     * all separators are kept as they are. Used for queries, fragments and form bodies.
     */
    fun maskPairs(text: String): String = text.split('&').joinToString("&") { pair ->
        val equals = pair.indexOf('=')
        if (equals < 0) {
            pair
        } else if (isSensitiveName(decode(pair.substring(0, equals)))) {
            pair.substring(0, equals + 1) + MASK
        } else {
            pair
        }
    }

    // endregion

    // region Bodies

    /**
     * Masks secrets in text that is about to be copied, shared or stored.
     * - A form body (`application/x-www-form-urlencoded`) is masked pair by pair.
     * - JSON that parses within the cap is masked key by key at any depth, byte for byte
     *   otherwise: when nothing is sensitive the original text comes back unchanged.
     * - Anything else (truncated JSON, XML, odd text) gets best-effort masking of
     *   `"name": "value"`, and a value cut off at the end of the text is masked to the end.
     */
    fun maskBody(text: String, contentType: String? = null): String {
        if (contentType != null && "application/x-www-form-urlencoded" in contentType.lowercase()) {
            return maskPairs(text)
        }
        if (text.length <= MAX_PARSED_BODY_CHARS && isJsonContainer(text)) {
            return JsonKeyScanner.mask(text)
        }
        return maskStringPairs(text)
    }

    /** A capture with its text masked; captures without text come back as they are. */
    fun maskCapture(body: BodyCapture, contentType: String?): BodyCapture = when (body) {
        is BodyCapture.Captured -> body.copy(content = maskBody(body.content, contentType))
        is BodyCapture.Truncated -> body.copy(content = maskBody(body.content, contentType))
        is BodyCapture.Incomplete -> body.copy(content = maskBody(body.content, contentType))
        else -> body
    }

    /** [maskBody] for the JSON documents only; null when [body] is not a parseable JSON object or array. */
    fun maskJsonOrNull(body: String): String? =
        if (body.length <= MAX_PARSED_BODY_CHARS && isJsonContainer(body)) JsonKeyScanner.mask(body) else null

    private fun isJsonContainer(text: String): Boolean {
        val trimmed = text.trim()
        return try {
            when (trimmed.firstOrNull()) {
                '{' -> JSONObject(trimmed)
                '[' -> JSONArray(trimmed)
                else -> return false
            }
            true
        } catch (_: JSONException) {
            false
        }
    }

    /** `"name" : "value"` with an optional missing closing quote when the text was cut. */
    private val stringPair = Regex(
        "\"([^\"\\\\]*+(?:\\\\.[^\"\\\\]*+)*+)\"(\\s*:\\s*)\"[^\"\\\\]*+(?:\\\\.[^\"\\\\]*+)*+(\"|\\z)",
        RegexOption.DOT_MATCHES_ALL,
    )

    private fun maskStringPairs(text: String): String {
        val output = StringBuilder()
        var cursor = 0
        for (match in stringPair.findAll(text)) {
            val name = match.groups[1]!!
            val colon = match.groups[2]!!
            if (!isSensitiveName(jsonUnescaped(name.value))) continue
            val closed = match.groups[3]!!.value.isNotEmpty()
            output.append(text, cursor, colon.range.last + 1).append('"').append(MASK)
            if (closed) output.append('"')
            cursor = match.range.last + 1
        }
        return output.append(text, cursor, text.length).toString()
    }

    internal fun jsonUnescaped(raw: String): String {
        if ('\\' !in raw) return raw
        return try {
            JSONArray("[\"$raw\"]").getString(0)
        } catch (_: JSONException) {
            raw
        }
    }

    /**
     * A localStorage value as it is written to disk: wholly masked for a sensitive key, otherwise
     * masked inside when it holds JSON or key-value text.
     */
    fun maskStorageValue(value: String, key: String?): String =
        if (key != null && isSensitiveName(key)) MASK else maskBody(value)

    // endregion

    /** [exchange] with sensitive headers, URL parameters and body text masked. */
    fun mask(exchange: HttpExchange): HttpExchange = exchange.copy(
        url = maskUrl(exchange.url),
        requestHeaders = maskHeaders(exchange.requestHeaders),
        requestBody = maskCapture(exchange.requestBody, exchange.requestHeader("content-type")),
        responseHeaders = maskHeaders(exchange.responseHeaders),
        responseBody = maskCapture(exchange.responseBody, exchange.responseHeader("content-type")),
    )

    private fun decode(value: String): String =
        try {
            URLDecoder.decode(value, "UTF-8")
        } catch (_: IllegalArgumentException) {
            value
        }
}

/** Replaces the value of every sensitive key in valid JSON, leaving every other character alone. */
private object JsonKeyScanner {

    private const val QUOTE = '"'
    private const val BACKSLASH = '\\'
    private const val COLON = ':'
    private val space = setOf(' ', '\t', '\n', '\r')
    private val opening = setOf('{', '[')
    private val closing = setOf('}', ']')

    fun mask(text: String): String {
        val replacement = "$QUOTE${Redactor.MASK}$QUOTE"
        val output = StringBuilder(text.length)
        var index = 0
        while (index < text.length) {
            if (text[index] != QUOTE) {
                output.append(text[index])
                index++
                continue
            }
            val start = index
            val end = stringEnd(text, start)
            output.append(text, start, end)
            index = end
            // A string followed by a colon is a key.
            val colonIndex = skipSpace(text, end)
            if (colonIndex >= text.length || text[colonIndex] != COLON) continue
            val key = text.substring(start + 1, maxOf(start + 1, end - 1))
            if (!Redactor.isSensitiveName(Redactor.jsonUnescaped(key))) continue
            val valueStart = skipSpace(text, colonIndex + 1)
            output.append(text, end, valueStart).append(replacement)
            index = valueEnd(text, valueStart)
        }
        return output.toString()
    }

    /** One past the closing quote of the string starting at [start]. */
    private fun stringEnd(text: String, start: Int): Int {
        var index = start + 1
        while (index < text.length) {
            if (text[index] == BACKSLASH) {
                index += 2
                continue
            }
            if (text[index] == QUOTE) return index + 1
            index++
        }
        return text.length
    }

    private fun skipSpace(text: String, from: Int): Int {
        var index = from
        while (index < text.length && text[index] in space) index++
        return index
    }

    /** One past the JSON value that starts at [start]. */
    private fun valueEnd(text: String, start: Int): Int {
        if (start >= text.length) return start
        if (text[start] == QUOTE) return stringEnd(text, start)
        var index = start
        if (text[start] in opening) {
            var depth = 0
            while (index < text.length) {
                val character = text[index]
                if (character == QUOTE) {
                    index = stringEnd(text, index)
                    continue
                }
                if (character in opening) depth++
                if (character in closing) depth--
                index++
                if (depth == 0) break
            }
            return index
        }
        while (index < text.length && text[index] !in closing && text[index] !in space && text[index] != ',') index++
        return index
    }
}
