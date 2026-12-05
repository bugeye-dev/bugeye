package dev.bugeye.runtime.export

import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture
import dev.bugeye.runtime.mocking.MockRule
import dev.bugeye.runtime.privacy.Redactor
import java.io.StringWriter
import java.io.Writer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.CancellationException
import org.json.JSONArray
import org.json.JSONObject

/**
 * Turns captured exchanges into a HAR 1.2 document, as `spec/har.md` describes.
 *
 * Masked by default: header values, URL parameters, cookie values and body keys go through
 * [Redactor] before anything is written. Unmasked output is for a tester who asked for it.
 */
internal class HarExporter(
    private val masked: Boolean = true,
    private val creatorVersion: String = BugeyeBuild.VERSION,
) {

    /** The HAR as JSON text, entries ordered by start time (oldest first). Tests and small inputs; export uses [write]. */
    fun text(exchanges: List<HttpExchange>): String = StringWriter().also { write(exchanges, it) }.toString()

    /**
     * Writes the HAR to [out] one entry at a time, so memory holds about one exchange plus buffers
     * however many calls there are. The bytes are those of `document(exchanges).toString(2)`:
     * each entry is rendered with the same JSON library and indented to its place. [isCancelled] is
     * checked between entries; true throws [CancellationException].
     */
    fun write(exchanges: List<HttpExchange>, out: Writer, isCancelled: () -> Boolean = { false }) {
        val order = orderOf(exchanges)
        // Render the frame around two stand-in lines for the entries, then cut between them, so the
        // surrounding text is exactly what the library prints.
        val frame = frameWith(JSONArray().put(PLACEHOLDER).put(PLACEHOLDER)).toString(2)
        if (order.isEmpty()) {
            out.write(frameWith(JSONArray()).toString(2))
            return
        }
        val marker = frame.indexOf("\"$PLACEHOLDER\"")
        val lineStart = frame.lastIndexOf('\n', marker) + 1
        val lineEnd = frame.indexOf('\n', frame.indexOf("\"$PLACEHOLDER\"", marker + 1))
        out.write(frame, 0, lineStart)
        val indent = " ".repeat(marker - lineStart)
        var first = true
        for (index in order) {
            if (isCancelled()) throw CancellationException("export cancelled")
            if (!first) out.write(",\n")
            first = false
            out.write(indent)
            out.write(entry(exchanges[index]).toString(2).replace("\n", "\n$indent"))
        }
        out.write(frame, lineEnd, frame.length - lineEnd)
    }

    fun document(exchanges: List<HttpExchange>): JSONObject {
        val entries = JSONArray().also { array -> orderOf(exchanges).forEach { array.put(entry(exchanges[it])) } }
        return frameWith(entries)
    }

    private fun frameWith(entries: JSONArray): JSONObject = JSONObject().put(
        "log",
        JSONObject()
            .put("version", "1.2")
            .put("creator", JSONObject().put("name", "Bugeye").put("version", creatorVersion))
            .put("entries", entries),
    )

    /**
     * Indexes of [exchanges] ordered by start time, oldest first. The input is usually newest first,
     * so a later index is older on a tie. Reads each exchange once, and keeps no reference to it.
     */
    private fun orderOf(exchanges: List<HttpExchange>): List<Int> {
        val starts = LongArray(exchanges.size) { exchanges[it].startedAtMillis }
        return exchanges.indices.sortedWith(compareBy<Int>({ starts[it] }, { -it }))
    }

    // ---- Entry ----

    private fun entry(exchange: HttpExchange): JSONObject {
        val state = stateOf(exchange)
        val duration = if (state == State.IN_FLIGHT) 0L else maxOf(0L, exchange.durationMillis)
        // The time until the headers arrived is the wait; the rest of the call is the receive. All
        // zero while in flight. `timeToHeadersMillis` defaults to the duration, so then it is all wait.
        val wait = if (state == State.IN_FLIGHT) 0L else minOf(duration, maxOf(0L, exchange.timeToHeadersMillis))
        return JSONObject()
            .put("startedDateTime", timestamp(exchange.startedAtMillis))
            .put("time", duration)
            .put("request", request(exchange))
            .put("response", response(exchange, state))
            .put("cache", JSONObject())
            .put(
                "timings",
                JSONObject().put("blocked", -1).put("dns", -1).put("connect", -1).put("ssl", -1)
                    .put("send", 0).put("wait", wait).put("receive", duration - wait),
            )
            .put("_bugeye", custom(exchange, state))
    }

    private enum class State(val specName: String) {
        IN_FLIGHT("inFlight"),
        COMPLETED("completed"),
        FAILED("failed"),
    }

    /** The state the interceptor recorded. Headers in with the body still streaming is `inFlight`. */
    private fun stateOf(exchange: HttpExchange): State = when (exchange.state) {
        HttpExchange.State.IN_FLIGHT -> State.IN_FLIGHT
        HttpExchange.State.COMPLETED -> State.COMPLETED
        HttpExchange.State.FAILED -> State.FAILED
    }

    // ---- Request ----

    private fun request(exchange: HttpExchange): JSONObject {
        val url = if (masked) Redactor.maskUrl(exchange.url) else exchange.url
        val headers = pairs(exchange.requestHeaders)
        val contentType = headerValue(headers, "Content-Type")
        val request = JSONObject()
            .put("method", exchange.method)
            .put("url", url)
            .put("httpVersion", "unknown")
            .put("headers", headersJson(headers))
            .put("cookies", requestCookies(exchange.requestHeaders))
            .put("queryString", queryString(url))
            .put("headersSize", -1)
            .put("bodySize", bodySize(exchange.requestBody))
        val text = bodyText(exchange.requestBody, contentType)
        val binary = (maskedBinary(exchange.requestBody, contentType) as? BodyCapture.Binary)?.base64
        if (text != null) {
            request.put("postData", JSONObject().put("mimeType", contentType.orEmpty()).put("text", text))
        } else if (binary != null) {
            request.put(
                "postData",
                JSONObject().put("mimeType", contentType.orEmpty()).put("text", binary).put("_encoding", "base64"),
            )
        }
        return request
    }

    private fun requestCookies(headers: List<Pair<String, String>>): JSONArray = JSONArray().also { array ->
        for ((name, value) in headers) {
            if (!name.equals("Cookie", ignoreCase = true)) continue
            for (part in value.split(';')) {
                val trimmed = part.trim()
                if (trimmed.isEmpty()) continue
                val (cookieName, cookieValue) = splitPair(trimmed)
                array.put(JSONObject().put("name", cookieName).put("value", if (masked) Redactor.MASK else cookieValue))
            }
        }
    }

    // ---- Response ----

    private fun response(exchange: HttpExchange, state: State): JSONObject {
        if (state != State.COMPLETED) return unansweredResponse(exchange, state)
        val headers = pairs(exchange.responseHeaders)
        val contentType = headerValue(headers, "Content-Type")
        val content = JSONObject()
            .put("size", maxOf(0L, bodySize(exchange.responseBody)))
            .put("mimeType", contentType ?: "x-unknown")
        bodyText(exchange.responseBody, contentType)?.let { content.put("text", it) }
        (maskedBinary(exchange.responseBody, contentType) as? BodyCapture.Binary)?.base64?.let { content.put("text", it).put("encoding", "base64") }
        val location = headerValue(headers, "Location").orEmpty()
        return JSONObject()
            .put("status", exchange.responseCode ?: 0)
            .put("statusText", exchange.responseMessage.orEmpty())
            .put("httpVersion", "unknown")
            .put("headers", headersJson(headers))
            .put("cookies", responseCookies(exchange.responseHeaders))
            .put("content", content)
            .put("redirectURL", if (masked) Redactor.maskUrl(location) else location)
            .put("headersSize", -1)
            .put("bodySize", bodySize(exchange.responseBody))
    }

    /** Still in flight, or failed before a response: status 0 and an empty body. */
    private fun unansweredResponse(exchange: HttpExchange, state: State): JSONObject {
        val response = JSONObject()
            .put("status", 0)
            .put("statusText", "")
            .put("httpVersion", "unknown")
            .put("headers", JSONArray())
            .put("cookies", JSONArray())
            .put("content", JSONObject().put("size", 0).put("mimeType", "x-unknown"))
            .put("redirectURL", "")
            .put("headersSize", -1)
            .put("bodySize", -1)
        if (state == State.FAILED) response.put("_error", exchange.error ?: "Failed")
        return response
    }

    private fun responseCookies(headers: List<Pair<String, String>>): JSONArray = JSONArray().also { array ->
        for ((name, value) in headers) {
            if (name.equals("Set-Cookie", ignoreCase = true)) setCookie(value)?.let { array.put(it) }
        }
    }

    private fun setCookie(text: String): JSONObject? {
        val parts = text.split(';').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        val (name, value) = splitPair(parts.first())
        val cookie = JSONObject().put("name", name).put("value", if (masked) Redactor.MASK else value)
        for (attribute in parts.drop(1)) {
            val (key, attributeValue) = splitPair(attribute)
            when (key.lowercase(Locale.ROOT)) {
                "path" -> cookie.put("path", attributeValue)
                "domain" -> cookie.put("domain", attributeValue)
                "expires" -> parseCookieDate(attributeValue)?.let { cookie.put("expires", timestamp(it)) }
                "httponly" -> cookie.put("httpOnly", true)
                "secure" -> cookie.put("secure", true)
            }
        }
        return cookie
    }

    // ---- _bugeye ----

    private fun custom(exchange: HttpExchange, state: State): JSONObject {
        val custom = JSONObject()
            .put("id", exchangeId(exchange.id))
            .put("state", state.specName)
            .put("requestBodyState", bodyState(exchange.requestBody))
            .put("responseBodyState", if (state == State.COMPLETED) bodyState(exchange.responseBody) else JSONObject().put("state", "absent"))
        exchange.mock?.let { mock ->
            custom.put(
                "mock",
                JSONObject().put("ruleId", mock.ruleId).put("ruleName", mock.ruleName)
                    .put("action", mock.action.specName).put("delayMs", mock.delayMillis),
            )
        }
        if (exchange.redirectHop) custom.put("redirectHop", true)
        return custom
    }

    // ---- Helpers ----

    /** The body text a HAR carries, masked when exporting masked; null when the body has none. */
    private fun bodyText(body: BodyCapture, contentType: String?): String? {
        val text = when (body) {
            is BodyCapture.Captured -> body.content
            is BodyCapture.Truncated -> body.content
            is BodyCapture.Incomplete -> body.content
            else -> return null
        }
        return if (masked) Redactor.maskBody(text, contentType) else text
    }

    /** A binary body as it is exported: when masked, text inside it is masked and an encoded one loses its bytes. */
    private fun maskedBinary(body: BodyCapture, contentType: String?): BodyCapture =
        if (masked) Redactor.maskCapture(body, contentType) else body

    /** Headers in order, sensitive values masked when exporting masked. */
    private fun pairs(list: List<Pair<String, String>>): List<Pair<String, String>> =
        if (masked) Redactor.maskHeaders(list) else list

    private fun headersJson(headers: List<Pair<String, String>>): JSONArray = JSONArray().also { array ->
        headers.forEach { (name, value) -> array.put(JSONObject().put("name", name).put("value", value)) }
    }

    private fun headerValue(headers: List<Pair<String, String>>, name: String): String? =
        headers.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second

    companion object {
        private const val PLACEHOLDER = "@entries@"

        /** `bodySize`: the known byte count, 0 for no body, and -1 when the size is unknown. */
        fun bodySize(body: BodyCapture): Long = when (body) {
            BodyCapture.Absent -> 0
            BodyCapture.Pending -> -1
            is BodyCapture.Captured -> body.byteCount
            is BodyCapture.Truncated -> body.byteCount
            is BodyCapture.Incomplete -> body.byteCount
            is BodyCapture.Binary -> body.byteCount
            is BodyCapture.TooLarge -> body.byteCount
            is BodyCapture.NotReadable -> -1
        }

        /** The body-capture object without `text` and `encoding`: `byteCount` and `reason` whenever known. */
        fun bodyState(body: BodyCapture): JSONObject = when (body) {
            BodyCapture.Absent -> JSONObject().put("state", "absent")
            BodyCapture.Pending -> JSONObject().put("state", "pending")
            is BodyCapture.Captured -> JSONObject().put("state", "captured").put("byteCount", body.byteCount)
            is BodyCapture.Truncated -> JSONObject().put("state", "truncated").put("byteCount", body.byteCount)
                .put("reason", "cut at the capture limit")
            is BodyCapture.Incomplete -> JSONObject().put("state", "incomplete").put("byteCount", body.byteCount)
                .put("reason", "the body ended before it was fully read")
            is BodyCapture.Binary -> JSONObject().put("state", "binary").put("byteCount", body.byteCount).also {
                when {
                    body.reason != null -> it.put("reason", body.reason)
                    body.base64 == null -> it.put("reason", "binary body larger than the capture limit, not kept")
                }
            }
            is BodyCapture.TooLarge -> JSONObject().put("state", "tooLarge").put("byteCount", body.byteCount)
                .put("reason", "larger than the capture limit")
            is BodyCapture.NotReadable -> JSONObject().put("state", "notReadable").put("reason", body.reason)
        }

        /** Android call ids are counters; the spec wants UUIDs. The counter fills the first and last groups. */
        fun exchangeId(counter: Long): String =
            String.format(Locale.ROOT, "%08x-0001-4000-8000-%012x", counter and 0xFFFFFFFFL, counter and 0xFFFFFFFFFFFFL)

        /** `[{name, value}]` from the query of [url], in order, percent-decoded (`+` stays). A `#fragment` is not part of it. */
        fun queryString(url: String): JSONArray {
            val result = JSONArray()
            MockRule.queryItems(url).forEach { (name, value) ->
                result.put(JSONObject().put("name", name).put("value", value))
            }
            return result
        }

        /** `name=value` into its two halves; text without `=` is all name. */
        private fun splitPair(text: String): Pair<String, String> {
            val equals = text.indexOf('=')
            return if (equals < 0) text to "" else text.substring(0, equals) to text.substring(equals + 1)
        }

        /** ISO 8601 UTC with milliseconds, e.g. `2026-12-05T10:40:00.000Z`. */
        fun timestamp(epochMillis: Long): String = timestamp(Date(epochMillis))

        private fun timestamp(date: Date): String =
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(date)

        private val COOKIE_DATES = listOf("EEE, dd MMM yyyy HH:mm:ss zzz", "EEE, dd-MMM-yyyy HH:mm:ss zzz", "EEE, dd-MMM-yy HH:mm:ss zzz")

        private fun parseCookieDate(text: String): Date? = COOKIE_DATES.firstNotNullOfOrNull { pattern ->
            try {
                SimpleDateFormat(pattern, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC"); isLenient = false }.parse(text)
            } catch (_: Exception) {
                null
            }
        }
    }
}
