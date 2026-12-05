package dev.bugeye.runtime.mocking

import dev.bugeye.mocking.FailKind
import dev.bugeye.network.HttpExchange
import dev.bugeye.runtime.network.textOrNull
import dev.bugeye.runtime.persist.Base64Codec
import org.json.JSONArray
import org.json.JSONObject

/** One editable name/value line of a list editor. [key] only identifies the line in the UI. */
internal data class PairRow(val key: Int, val name: String = "", val value: String = "")

internal enum class ActionKind(val label: String) {
    RESPOND("Respond"),
    FAIL("Fail"),
    PASSTHROUGH("Pass through"),
}

/**
 * What the mock editor holds while a rule is being edited: plain strings and rows, as typed. It
 * turns into a [MockRule] only when it is valid, so a half-typed form can never be saved.
 */
internal data class MockEditorDraft(
    val name: String = "",
    /** One of [METHODS], or any other uppercase method an existing rule has. */
    val method: String = ANY,
    val urlType: MockMatchType = MockMatchType.CONTAINS,
    val pattern: String = "",
    val caseSensitive: Boolean = false,
    val query: List<PairRow> = emptyList(),
    val headerConditions: List<PairRow> = emptyList(),
    val action: ActionKind = ActionKind.RESPOND,
    val status: String = "200",
    val responseHeaders: List<PairRow> = emptyList(),
    val bodyEncoding: MockBodyEncoding = MockBodyEncoding.UTF8,
    val body: String = "",
    val failure: FailKind = FailKind.CONNECTION_LOST,
    val failureMessage: String = "",
    val delay: String = "0",
    val nextRowKey: Int = 0,
) {
    private val statusCode: Int? get() = status.trim().toIntOrNull()?.takeIf { it in 100..599 }
    private val delayMs: Long? get() = delay.trim().ifEmpty { "0" }.toLongOrNull()?.takeIf { it >= 0 }

    /** Why the rule cannot be saved yet, or null when it can. */
    val problem: String?
        get() = when {
            pattern.isBlank() -> "Enter the URL to match"
            urlType == MockMatchType.REGEX && pattern.trim().length > MockRule.MAX_PATTERN_LENGTH ->
                "A pattern can be at most ${MockRule.MAX_PATTERN_LENGTH} characters"
            urlType == MockMatchType.REGEX && !MockRule.isValidRegex(pattern.trim()) ->
                "This pattern is not a valid regular expression"
            delayMs == null -> "Delay must be a whole number of milliseconds"
            action == ActionKind.RESPOND && statusCode == null -> "Status must be 100 to 599"
            action == ActionKind.RESPOND && bodyEncoding == MockBodyEncoding.BASE64 &&
                Base64Codec.decode(body) == null -> "The body is not valid base64"
            action == ActionKind.FAIL && failure == FailKind.CUSTOM && failureMessage.isBlank() ->
                "A custom failure needs a message"
            else -> null
        }

    val isValid: Boolean get() = problem == null

    /** The rule this draft describes; null while [problem] is set. */
    fun toRule(id: String, enabled: Boolean): MockRule? {
        if (!isValid) return null
        fun conditions(rows: List<PairRow>) =
            rows.filter { it.name.isNotBlank() }.map { MockCondition(it.name.trim(), it.value.ifEmpty { null }) }
        return MockRule(
            id = id,
            name = name.trim(),
            enabled = enabled,
            match = MockRule.Match(
                method = method.takeIf { it != ANY },
                url = MockRule.UrlMatch(urlType, pattern.trim(), caseSensitive),
                query = conditions(query),
                headers = conditions(headerConditions),
            ),
            action = when (action) {
                ActionKind.RESPOND -> MockRule.Action.Respond(
                    status = statusCode ?: 200,
                    headers = responseHeaders.filter { it.name.isNotBlank() }.map { MockHeader(it.name.trim(), it.value) },
                    body = body,
                    bodyEncoding = bodyEncoding,
                )
                ActionKind.FAIL -> MockRule.Action.Fail(failure, failureMessage.trim().ifEmpty { null })
                ActionKind.PASSTHROUGH -> MockRule.Action.Passthrough
            },
            delayMs = (delayMs ?: 0).coerceAtMost(MockRule.MAX_DELAY_MS),
        )
    }

    /**
     * This draft as text that survives a configuration change or process death. The saved-state
     * bundle is small, so the body is left out (the screen saves it on its own, when it is short).
     */
    fun toSavedState(): String {
        fun rows(list: List<PairRow>) = JSONArray().also { array ->
            list.forEach { array.put(JSONObject().put("k", it.key).put("n", it.name).put("v", it.value)) }
        }
        return JSONObject()
            .put("name", name).put("method", method).put("urlType", urlType.name).put("pattern", pattern)
            .put("caseSensitive", caseSensitive).put("query", rows(query)).put("headers", rows(headerConditions))
            .put("action", action.name).put("status", status).put("responseHeaders", rows(responseHeaders))
            .put("bodyEncoding", bodyEncoding.name).put("failure", failure.name)
            .put("failureMessage", failureMessage).put("delay", delay).put("nextRowKey", nextRowKey)
            .toString()
    }

    companion object {
        /** The draft [toSavedState] wrote, with an empty body, or null when [saved] cannot be read. */
        fun fromSavedState(saved: String): MockEditorDraft? = try {
            val json = JSONObject(saved)
            fun rows(key: String): List<PairRow> {
                val array = json.getJSONArray(key)
                return (0 until array.length()).map {
                    val row = array.getJSONObject(it)
                    PairRow(row.getInt("k"), row.getString("n"), row.getString("v"))
                }
            }
            MockEditorDraft(
                name = json.getString("name"),
                method = json.getString("method"),
                urlType = MockMatchType.valueOf(json.getString("urlType")),
                pattern = json.getString("pattern"),
                caseSensitive = json.getBoolean("caseSensitive"),
                query = rows("query"),
                headerConditions = rows("headers"),
                action = ActionKind.valueOf(json.getString("action")),
                status = json.getString("status"),
                responseHeaders = rows("responseHeaders"),
                bodyEncoding = MockBodyEncoding.valueOf(json.getString("bodyEncoding")),
                failure = FailKind.valueOf(json.getString("failure")),
                failureMessage = json.getString("failureMessage"),
                delay = json.getString("delay"),
                nextRowKey = json.getInt("nextRowKey"),
            )
        } catch (_: Exception) {
            null
        }

        /** The longest body the editor puts in saved state; a longer one is rebuilt from the rule. */
        const val MAX_SAVED_BODY = 100_000

        /**
         * How "Mock this call" matches [call]. A path longer than `/` becomes a prefix on scheme, host
         * and path, so the rule follows that endpoint whatever its query. A call on `/` (a GraphQL or RPC
         * endpoint at the root) or on no path gets an exact match of the full URL: a prefix on the host
         * alone would catch every call it makes.
         */
        internal fun callMatch(call: HttpExchange): Pair<MockMatchType, String> {
            val withoutQuery = call.url.substringBefore('#').substringBefore('?')
            return if (call.path.length > 1) MockMatchType.PREFIX to withoutQuery else MockMatchType.EXACT to call.url
        }

        const val ANY = "ANY"
        val METHODS = listOf(ANY, "GET", "POST", "PUT", "PATCH", "DELETE")
        private const val DEFAULT_CONTENT_TYPE = "application/json"

        /**
         * The form for [rule] (edit), for a new rule seeded from [prefill] ("Mock this call": the
         * same method, a URL match from [callMatch], the real status, content type and body), or an
         * empty new rule. A new response starts with an explicit `Content-Type` to edit, since the
         * spec has no implicit one.
         */
        fun from(rule: MockRule?, prefill: HttpExchange?): MockEditorDraft {
            var next = 0
            fun rows(pairs: List<Pair<String, String>>) = pairs.map { PairRow(next++, it.first, it.second) }
            if (rule != null) {
                val respond = rule.action as? MockRule.Action.Respond
                val fail = rule.action as? MockRule.Action.Fail
                val headers = respond?.headers?.map { it.name to it.value } ?: listOf("Content-Type" to DEFAULT_CONTENT_TYPE)
                return MockEditorDraft(
                    name = rule.name,
                    method = rule.match.method ?: ANY,
                    urlType = rule.match.url.type,
                    pattern = rule.match.url.value,
                    caseSensitive = rule.match.url.caseSensitive,
                    query = rows(rule.match.query.map { it.name to it.value.orEmpty() }),
                    headerConditions = rows(rule.match.headers.map { it.name to it.value.orEmpty() }),
                    action = when (rule.action) {
                        is MockRule.Action.Respond -> ActionKind.RESPOND
                        is MockRule.Action.Fail -> ActionKind.FAIL
                        MockRule.Action.Passthrough -> ActionKind.PASSTHROUGH
                    },
                    status = (respond?.status ?: 200).toString(),
                    responseHeaders = rows(headers),
                    bodyEncoding = respond?.bodyEncoding ?: MockBodyEncoding.UTF8,
                    body = respond?.body.orEmpty(),
                    failure = fail?.error ?: FailKind.CONNECTION_LOST,
                    failureMessage = fail?.message.orEmpty(),
                    delay = rule.delayMs.toString(),
                    nextRowKey = next,
                )
            }
            val contentType = prefill?.responseHeader("Content-Type") ?: DEFAULT_CONTENT_TYPE
            val path = prefill?.path.orEmpty()
            val (urlType, pattern) = prefill?.let(::callMatch) ?: (MockMatchType.CONTAINS to "")
            return MockEditorDraft(
                name = if (prefill == null) "" else "Mock ${path.take(40)}",
                method = prefill?.method?.uppercase() ?: ANY,
                urlType = urlType,
                pattern = pattern,
                status = (prefill?.responseCode ?: 200).toString(),
                responseHeaders = rows(listOf("Content-Type" to contentType)),
                body = prefill?.responseBody?.textOrNull().orEmpty(),
                nextRowKey = next,
            )
        }
    }
}
