package dev.bugeye.runtime.mocking

import dev.bugeye.mocking.FailKind
import dev.bugeye.mocking.MockHeaderRules
import dev.bugeye.mocking.MockOutcome
import dev.bugeye.runtime.persist.Base64Codec
import dev.bugeye.runtime.persist.ReadNotes
import dev.bugeye.runtime.persist.SpecFormatException
import dev.bugeye.runtime.persist.SpecJson
import dev.bugeye.runtime.persist.UnknownContentException
import dev.bugeye.runtime.privacy.Redactor
import java.io.ByteArrayOutputStream
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

internal data class MockCondition(val name: String, val value: String? = null)

internal data class MockHeader(val name: String, val value: String)

internal enum class MockMatchType(val specName: String, val label: String) {
    CONTAINS("contains", "Contains"),
    EXACT("exact", "Exact"),
    PREFIX("prefix", "Prefix"),
    REGEX("regex", "Regex"),
    ;

    companion object {
        fun fromSpecName(name: String): MockMatchType? = entries.firstOrNull { it.specName == name }
    }
}

internal enum class MockBodyEncoding(val specName: String) {
    UTF8("utf8"),
    BASE64("base64"),
    ;

    companion object {
        fun fromSpecName(name: String): MockBodyEncoding? = entries.firstOrNull { it.specName == name }
    }
}

internal fun FailKind.label(): String = when (this) {
    FailKind.TIMEOUT -> "Timeout"
    FailKind.OFFLINE -> "Offline"
    FailKind.CONNECTION_LOST -> "Connection lost"
    FailKind.CANNOT_CONNECT -> "Cannot connect"
    FailKind.DNS_FAILURE -> "DNS failure"
    FailKind.TLS -> "TLS failure"
    FailKind.CANCELLED -> "Cancelled"
    FailKind.CUSTOM -> "Custom message"
}

internal data class MockRule(
    val id: String = SpecJson.newId(),
    val name: String,
    val enabled: Boolean = true,
    val match: Match,
    val action: Action,
    val delayMs: Long = 0,
    /** Who made the rule when it was not the person at the device, such as "bridge". Kept in the file. */
    val source: String? = null,
) {
    data class UrlMatch(
        val type: MockMatchType = MockMatchType.CONTAINS,
        val value: String,
        val caseSensitive: Boolean = false,
    )

    data class Match(
        val method: String? = null,
        val url: UrlMatch,
        val query: List<MockCondition> = emptyList(),
        val headers: List<MockCondition> = emptyList(),
    )

    sealed interface Action {
        /** No implicit Content-Type, only the listed headers are sent. */
        data class Respond(
            val status: Int,
            val headers: List<MockHeader>,
            val body: String,
            val bodyEncoding: MockBodyEncoding = MockBodyEncoding.UTF8,
        ) : Action

        data class Fail(val error: FailKind, val message: String? = null) : Action

        data object Passthrough : Action
    }

    private val compiledRegex: Regex? by lazy {
        if (match.url.type != MockMatchType.REGEX) {
            null
        } else {
            if (match.url.value.length > MAX_PATTERN_LENGTH) return@lazy null
            try {
                Regex(match.url.value, if (match.url.caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE))
            } catch (_: Exception) {
                null
            }
        }
    }

    /** Set after a regex ran past [REGEX_BUDGET_MS], so the rule is skipped from then on. */
    @Volatile
    var isRegexTooSlow: Boolean = false
        private set

    @Volatile
    var isRegexBroken: Boolean = false
        private set

    val cannotMatch: Boolean
        get() = match.url.type == MockMatchType.REGEX && (compiledRegex == null || isRegexTooSlow || isRegexBroken)

    fun matches(requestMethod: String, rawUrl: String, rawHeaders: List<Pair<String, String>> = emptyList()): Boolean {
        if (!enabled) return false
        // A rule the bridge made sees only what the bridge may show, or its hits would reveal masked values.
        val viaBridge = source == SOURCE_BRIDGE
        val url = if (viaBridge) Redactor.maskUrl(rawUrl) else rawUrl
        val requestHeaders = if (viaBridge) Redactor.maskHeaders(rawHeaders) else rawHeaders
        match.method?.takeIf { it.isNotEmpty() }?.let { if (!it.equals(requestMethod, ignoreCase = true)) return false }
        if (!urlMatches(url)) return false
        if (match.query.isNotEmpty()) {
            val items = queryItems(url)
            for (condition in match.query) {
                val found = items.any {
                    it.first == condition.name &&
                        (condition.value == null || it.second == condition.value)
                }
                if (!found) return false
            }
        }
        for (condition in match.headers) {
            val found = requestHeaders.any { (name, value) ->
                name.equals(condition.name, ignoreCase = true) && (condition.value == null || value == condition.value)
            }
            if (!found) return false
        }
        return true
    }

    private fun urlMatches(url: String): Boolean {
        val rule = match.url
        if (rule.value.isEmpty()) return false
        val ignoreCase = !rule.caseSensitive
        return when (rule.type) {
            MockMatchType.CONTAINS -> url.contains(rule.value, ignoreCase)
            MockMatchType.EXACT -> url.equals(rule.value, ignoreCase)
            MockMatchType.PREFIX -> url.startsWith(rule.value, ignoreCase)
            MockMatchType.REGEX -> regexMatches(url)
        }
    }

    /** Timeout means no match and marks the rule slow, any other error marks it broken. */
    private fun regexMatches(url: String): Boolean {
        val regex = compiledRegex ?: return false
        if (isRegexTooSlow || isRegexBroken) return false
        return try {
            regex.containsMatchIn(DeadlineCharSequence(url, System.nanoTime() + REGEX_BUDGET_MS * 1_000_000))
        } catch (_: RegexTimeout) {
            isRegexTooSlow = true
            false
        } catch (_: Throwable) {
            isRegexBroken = true
            false
        }
    }

    fun toOutcome(): MockOutcome = when (val current = action) {
        is Action.Respond -> MockOutcome.Respond(
            code = current.status,
            headers = current.headers.map { it.name to it.value },
            bodyBase64 = when (current.bodyEncoding) {
                MockBodyEncoding.UTF8 -> Base64Codec.encode(current.body.toByteArray(Charsets.UTF_8))
                MockBodyEncoding.BASE64 -> current.body
            },
            delayMillis = delayMs,
            ruleId = id,
            ruleName = name,
        )

        is Action.Fail -> MockOutcome.Fail(current.error, current.message, delayMs, id, name)

        Action.Passthrough -> MockOutcome.Passthrough(delayMs, id, name)
    }

    val summary: String
        get() = when (val current = action) {
            is Action.Respond -> "Mock ${current.status}"
            is Action.Fail -> "Fail: " + (current.message?.takeIf { it.isNotEmpty() } ?: current.error.label())
            Action.Passthrough -> "Pass through"
        }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("enabled", enabled)
        put(
            "match",
            JSONObject().apply {
                match.method?.takeIf { it.isNotEmpty() }?.let { put("method", it.uppercase(Locale.ROOT)) }
                put(
                    "url",
                    JSONObject().apply {
                        put("type", match.url.type.specName)
                        put("value", match.url.value)
                        if (match.url.caseSensitive) put("caseSensitive", true)
                    },
                )
                if (match.query.isNotEmpty()) put("query", conditions(match.query))
                if (match.headers.isNotEmpty()) put("headers", conditions(match.headers))
            },
        )
        put("action", actionJson(action))
        if (delayMs != 0L) put("delayMs", delayMs)
        source?.let { put("source", it) }
    }

    private fun conditions(list: List<MockCondition>) = JSONArray().also { array ->
        list.forEach { condition ->
            array.put(
                JSONObject().apply {
                    put("name", condition.name)
                    condition.value?.let { put("value", it) }
                },
            )
        }
    }

    private fun actionJson(action: Action): JSONObject = JSONObject().apply {
        when (action) {
            is Action.Respond -> {
                put("type", "respond")
                put("status", action.status)
                put(
                    "headers",
                    JSONArray().also { array ->
                        action.headers.forEach { array.put(JSONObject().put("name", it.name).put("value", it.value)) }
                    },
                )
                put("body", action.body)
                if (action.bodyEncoding != MockBodyEncoding.UTF8) put("bodyEncoding", action.bodyEncoding.specName)
            }

            is Action.Fail -> {
                put("type", "fail")
                put("error", action.error.specName)
                action.message?.let { put("message", it) }
            }

            Action.Passthrough -> put("type", "passthrough")
        }
    }

    companion object {
        /** The [source] of rules added over the AI bridge. */
        const val SOURCE_BRIDGE = "bridge"

        const val MAX_DELAY_MS = 60_000L

        const val MAX_PATTERN_LENGTH = 1_000

        fun isValidRegex(pattern: String): Boolean = try {
            Regex(pattern)
            true
        } catch (_: Exception) {
            false
        }

        const val REGEX_BUDGET_MS = 50L

        private val RULE_KEYS = setOf("id", "name", "enabled", "match", "action", "delayMs", "source")
        private val MATCH_KEYS = setOf("method", "url", "query", "headers")
        private val URL_KEYS = setOf("type", "value", "caseSensitive")
        private val NAME_VALUE_KEYS = setOf("name", "value")
        private val RESPOND_KEYS = setOf("type", "status", "headers", "body", "bodyEncoding")
        private val FAIL_KEYS = setOf("type", "error", "message")
        private val PASSTHROUGH_KEYS = setOf("type")

        /** Unknown enum values or types throw [UnknownContentException], so the rule is skipped. */
        fun fromJson(json: JSONObject, notes: ReadNotes = ReadNotes()): MockRule {
            SpecJson.checkKeys(json, RULE_KEYS, notes)
            val matchJson = SpecJson.requiredObject(json, "match")
            SpecJson.checkKeys(matchJson, MATCH_KEYS, notes)
            val urlJson = SpecJson.requiredObject(matchJson, "url")
            SpecJson.checkKeys(urlJson, URL_KEYS, notes)
            val method = SpecJson.optString(matchJson, "method")
            if (method != null && !METHOD.matches(method)) throw SpecFormatException("method must be uppercase letters")
            val type = MockMatchType.fromSpecName(SpecJson.string(urlJson, "type"))
                ?: throw UnknownContentException("unknown match type")
            return MockRule(
                id = SpecJson.id(json, "id"),
                name = SpecJson.string(json, "name"),
                enabled = SpecJson.boolean(json, "enabled", true),
                match = Match(
                    method = method,
                    url = UrlMatch(
                        type = type,
                        value = SpecJson.string(urlJson, "value"),
                        caseSensitive = SpecJson.boolean(urlJson, "caseSensitive", false),
                    ),
                    query = conditionsOf(matchJson, "query", notes),
                    headers = conditionsOf(matchJson, "headers", notes),
                ),
                action = actionOf(SpecJson.requiredObject(json, "action"), notes),
                delayMs = minOf(SpecJson.duration(json, "delayMs", default = 0), MAX_DELAY_MS),
                source = SpecJson.optString(json, "source"),
            )
        }

        private val METHOD = Regex("^[A-Z]+$")

        private fun conditionsOf(json: JSONObject, key: String, notes: ReadNotes): List<MockCondition> {
            val array = SpecJson.array(json, key) ?: return emptyList()
            return SpecJson.objects(array).map { entry ->
                SpecJson.checkKeys(entry, NAME_VALUE_KEYS, notes)
                MockCondition(
                    name = SpecJson.string(entry, "name").also {
                        if (it.isEmpty()) throw SpecFormatException("empty name")
                    },
                    value = SpecJson.optString(entry, "value"),
                )
            }
        }

        private fun actionOf(json: JSONObject, notes: ReadNotes): Action = when (SpecJson.string(json, "type")) {
            "respond" -> {
                SpecJson.checkKeys(json, RESPOND_KEYS, notes)
                val status = SpecJson.long(json, "status")
                if (status !in 100..599) throw SpecFormatException("status out of range")
                val encodingName = SpecJson.optString(json, "bodyEncoding")
                val encoding = if (encodingName == null) {
                    MockBodyEncoding.UTF8
                } else {
                    MockBodyEncoding.fromSpecName(encodingName) ?: throw UnknownContentException("unknown encoding")
                }
                val body = SpecJson.string(json, "body")
                if (encoding == MockBodyEncoding.BASE64 && Base64Codec.decode(body) == null) {
                    throw SpecFormatException("body is not valid base64")
                }
                Action.Respond(
                    status = status.toInt(),
                    headers = SpecJson.objects(SpecJson.requiredArray(json, "headers")).mapNotNull {
                        SpecJson.checkKeys(it, NAME_VALUE_KEYS, notes)
                        val header = MockHeader(
                            name = SpecJson.string(it, "name").also { name ->
                                if (name.isEmpty()) throw SpecFormatException("empty name")
                            },
                            value = SpecJson.string(it, "value"),
                        )
                        header.takeIf { h -> MockHeaderRules.isValid(h.name, h.value) }
                    },
                    body = body,
                    bodyEncoding = encoding,
                )
            }

            "fail" -> {
                SpecJson.checkKeys(json, FAIL_KEYS, notes)
                val error =
                    FailKind.fromSpecName(SpecJson.string(json, "error"))
                        ?: throw UnknownContentException("unknown error")
                val message = SpecJson.optString(json, "message")
                if (error == FailKind.CUSTOM && message == null) throw SpecFormatException("custom needs a message")
                Action.Fail(error, message)
            }

            "passthrough" -> {
                SpecJson.checkKeys(json, PASSTHROUGH_KEYS, notes)
                Action.Passthrough
            }

            else -> throw UnknownContentException("unknown action type")
        }

        fun queryItems(url: String): List<Pair<String, String>> {
            // Cut the fragment first, since a '?' inside it isn't a query.
            val withoutFragment = url.substringBefore('#')
            val mark = withoutFragment.indexOf('?')
            if (mark < 0) return emptyList()
            val query = withoutFragment.substring(mark + 1)
            return query.split('&').filter { it.isNotEmpty() }.map { pair ->
                val equals = pair.indexOf('=')
                val name = if (equals < 0) pair else pair.substring(0, equals)
                val value = if (equals < 0) "" else pair.substring(equals + 1)
                percentDecode(name) to percentDecode(value)
            }
        }

        fun percentDecode(text: String): String {
            if (text.indexOf('%') < 0) return text
            val out = ByteArrayOutputStream(text.length)
            var index = 0
            while (index < text.length) {
                if (text[index] == '%') {
                    val high = if (index + 2 < text.length) Character.digit(text[index + 1], 16) else -1
                    val low = if (index + 2 < text.length) Character.digit(text[index + 2], 16) else -1
                    if (high < 0 || low < 0) return text
                    out.write(high * 16 + low)
                    index += 3
                } else {
                    val codePoint = text.codePointAt(index)
                    out.write(String(Character.toChars(codePoint)).toByteArray(Charsets.UTF_8))
                    index += Character.charCount(codePoint)
                }
            }
            return String(out.toByteArray(), Charsets.UTF_8)
        }
    }
}

private class RegexTimeout : RuntimeException() {
    override fun fillInStackTrace(): Throwable = this
}

/** Checks the deadline on each read so a backtracking regex can't run past it. */
private class DeadlineCharSequence(
    private val text: CharSequence,
    private val deadlineNanos: Long,
    private val start: Int = 0,
    override val length: Int = text.length,
) : CharSequence {
    private var reads = 0

    override fun get(index: Int): Char {
        if ((++reads and 0xFF) == 0 && System.nanoTime() - deadlineNanos > 0) throw RegexTimeout()
        return text[start + index]
    }

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
        DeadlineCharSequence(text, deadlineNanos, start + startIndex, endIndex - startIndex)

    override fun toString(): String = text.subSequence(start, start + length).toString()
}
