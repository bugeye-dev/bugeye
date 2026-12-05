package dev.bugeye.runtime.privacy

import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture
import dev.bugeye.runtime.persist.Base64Codec
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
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
        for ((offset, character) in name.withIndex()) {
            if (!character.isLetterOrDigit()) {
                if (current.isNotEmpty()) result += current.toString()
                current.clear()
                previous = null
                continue
            }
            if (previous != null && current.isNotEmpty()) {
                val camel = previous.isLowerCase() && character.isUpperCase()
                // Last capital of an acronym followed by a lowercase letter: `OTPCode` gives `OTP`, `Code`.
                val acronym = previous.isUpperCase() && character.isUpperCase() &&
                    offset + 1 < name.length && name[offset + 1].isLowerCase()
                if (camel || acronym) {
                    result += current.toString()
                    current.clear()
                }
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
        headers.map { (name, value) -> name to maskHeaderValue(name, value) }

    /**
     * The mask for a sensitive header name; otherwise the value, run through the URL rule when it is
     * an absolute `http(s)` URL (`Location`, `Referer`, `Content-Location`).
     */
    fun maskHeaderValue(name: String, value: String): String = when {
        isSensitiveName(name) -> MASK
        value.startsWith("http://", ignoreCase = true) || value.startsWith("https://", ignoreCase = true) ->
            maskUrl(value)
        else -> value
    }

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

    /**
     * A capture with its text masked; captures without text come back as they are. A binary body
     * whose bytes are valid UTF-8 is masked as text and kept as base64. One still in a content
     * encoding can not be read, so only its size is kept.
     */
    fun maskCapture(body: BodyCapture, contentType: String?): BodyCapture = when (body) {
        is BodyCapture.Captured -> body.copy(content = maskBody(body.content, contentType))
        is BodyCapture.Truncated -> body.copy(content = maskBody(body.content, contentType))
        is BodyCapture.Incomplete -> body.copy(content = maskBody(body.content, contentType))
        is BodyCapture.Binary -> maskBinary(body, contentType)
        else -> body
    }

    private fun maskBinary(body: BodyCapture.Binary, contentType: String?): BodyCapture.Binary {
        val base64 = body.base64 ?: return body
        if (body.reason != null) return body.copy(base64 = null)
        val original = Base64Codec.decode(base64) ?: return body
        val text = strictUtf8(original) ?: return body
        val masked = maskBody(text, contentType)
        return if (masked == text) body else body.copy(base64 = Base64Codec.encode(masked.toByteArray(Charsets.UTF_8)))
    }

    /** [maskBody] for the JSON documents only; null when [body] is not a parseable JSON object or array. */
    fun maskJsonOrNull(body: String): String? =
        if (body.length <= MAX_PARSED_BODY_CHARS && isJsonContainer(body)) JsonKeyScanner.mask(body) else null

    /** Deeper nesting than this is not handed to the recursive `org.json` parser. */
    private const val MAX_PARSE_DEPTH = 256

    /** Whether brackets outside strings nest deeper than [limit]; one iterative pass. */
    private fun nestsDeeperThan(text: String, limit: Int): Boolean {
        var depth = 0
        var i = 0
        while (i < text.length) {
            when (text[i]) {
                '"' -> {
                    val end = quotedEnd(text, i + 1)
                    if (end < 0) return false
                    i = end
                }
                '{', '[' -> if (++depth > limit) return true
                '}', ']' -> depth--
            }
            i++
        }
        return false
    }

    internal fun isJsonContainer(text: String): Boolean {
        if (text.length > MAX_PARSED_BODY_CHARS || nestsDeeperThan(text, MAX_PARSE_DEPTH)) return false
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

    /**
     * Best-effort `"name" : "value"` masking in one linear pass (no regex, no recursion). At each
     * quote: a name string (backslash escapes the next character), optional whitespace, `:`,
     * optional whitespace, then a quoted value. A match is consumed whole, sensitive or not. When
     * the name is sensitive the value's contents become the mask; a value cut off at the end of the
     * text is masked to the end. An attempt that does not match moves on one character. A name with
     * no closing quote ends the scan, since nothing after it can be told apart from its content.
     */
    private fun maskStringPairs(text: String): String {
        val output = StringBuilder()
        var cursor = 0
        var index = text.indexOf('"')
        while (index in 0 until text.length) {
            val nameEnd = quotedEnd(text, index + 1)
            if (nameEnd < 0) break
            var at = skipWhitespace(text, nameEnd + 1)
            if (at < text.length && text[at] == ':') at = skipWhitespace(text, at + 1) else at = -1
            if (at < 0 || at >= text.length || text[at] != '"') {
                index = text.indexOf('"', index + 1)
                continue
            }
            val valueEnd = quotedEnd(text, at + 1)
            val closed = valueEnd >= 0
            val next = if (closed) valueEnd + 1 else text.length
            if (isSensitiveName(jsonUnescaped(text.substring(index + 1, nameEnd)))) {
                output.append(text, cursor, at).append('"').append(MASK)
                if (closed) output.append('"')
                cursor = next
            }
            index = text.indexOf('"', next)
        }
        return output.append(text, cursor, text.length).toString()
    }

    /** Index of the closing quote of a string whose contents start at [from]; -1 when there is none. */
    private fun quotedEnd(text: String, from: Int): Int {
        var i = from
        while (i < text.length) {
            val c = text[i]
            if (c == '\\') i += 2 else if (c == '"') return i else i++
        }
        return -1
    }

    private fun skipWhitespace(text: String, from: Int): Int {
        var i = from
        while (i < text.length && text[i] in " \t\n\r\u000B\u000C") i++
        return i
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

/** [bytes] as text, or null when they are not valid UTF-8. */
internal fun strictUtf8(bytes: ByteArray): String? = try {
    Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes))
        .toString()
} catch (_: CharacterCodingException) {
    null
}

/** Replaces the value of every sensitive key in valid JSON, leaving every other character alone. */
private object JsonKeyScanner {

    private const val QUOTE = '"'
    private const val BACKSLASH = '\\'
    private const val COLON = ':'
    private val space = setOf(' ', '\t', '\n', '\r')
    /** A string value that is itself JSON is masked inside this many levels at most. */
    private const val MAX_EMBEDDED_LEVELS = 3
    private val opening = setOf('{', '[')
    private val closing = setOf('}', ']')

    fun mask(text: String, level: Int = 0): String {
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
            index = end
            // A string followed by a colon is a key.
            val colonIndex = skipSpace(text, end)
            val isKey = colonIndex < text.length && text[colonIndex] == COLON
            if (!isKey && level < MAX_EMBEDDED_LEVELS) {
                val embedded = maskedEmbedded(text.substring(start, end), level)
                if (embedded != null) {
                    output.append(embedded)
                    continue
                }
            }
            output.append(text, start, end)
            if (!isKey) continue
            val key = text.substring(start + 1, maxOf(start + 1, end - 1))
            if (!Redactor.isSensitiveName(Redactor.jsonUnescaped(key))) continue
            val valueStart = skipSpace(text, colonIndex + 1)
            output.append(text, end, valueStart).append(replacement)
            index = valueEnd(text, valueStart)
        }
        return output.toString()
    }

    /**
     * A string value holding a JSON object or array: the quoted compact masked JSON when something
     * inside was masked, null when it is not JSON or nothing was masked.
     */
    private fun maskedEmbedded(literal: String, level: Int): String? {
        if (literal.length <= 2 || !literal.endsWith(QUOTE)) return null
        val text = Redactor.jsonUnescaped(literal.substring(1, literal.length - 1))
        val first = text.firstOrNull { it !in space } ?: return null
        val last = text.last { it !in space }
        if (first !in opening || last !in closing || !Redactor.isJsonContainer(text)) return null
        val masked = mask(text, level + 1)
        if (masked == text) return null
        val output = StringBuilder().append(QUOTE)
        var inString = false
        var index = 0
        while (index < masked.length) {
            val c = masked[index]
            if (inString) {
                if (c == BACKSLASH && index + 1 < masked.length) {
                    appendEscaped(output, c)
                    appendEscaped(output, masked[++index])
                    index++
                    continue
                }
                if (c == QUOTE) inString = false
            } else if (c == QUOTE) {
                inString = true
            } else if (c in space) {
                index++
                continue
            }
            appendEscaped(output, c)
            index++
        }
        return output.append(QUOTE).toString()
    }

    private fun appendEscaped(output: StringBuilder, c: Char) {
        when {
            c == QUOTE -> output.append("\\\"")
            c == BACKSLASH -> output.append("\\\\")
            c == '\n' -> output.append("\\n")
            c == '\r' -> output.append("\\r")
            c == '\t' -> output.append("\\t")
            c < ' ' -> output.append("\\u%04x".format(c.code))
            else -> output.append(c)
        }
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
