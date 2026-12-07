package dev.bugeye.runtime.mocking

import dev.bugeye.mocking.FailKind
import dev.bugeye.mocking.MockHeaderRules
import dev.bugeye.network.HttpExchange
import dev.bugeye.runtime.network.textOrNull
import dev.bugeye.runtime.persist.Base64Codec
import org.json.JSONArray
import org.json.JSONObject

internal data class PairRow(val key: Int, val name: String = "", val value: String = "")

internal enum class ActionKind(val label: String) {
    RESPOND("Respond"),
    FAIL("Fail"),
    PASSTHROUGH("Pass through"),
}

internal data class MockEditorDraft(
    val name: String = "",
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
    /** Shown under the body when the captured copy was cut short; not part of the rule. */
    val bodyNote: String? = null,
    val nextRowKey: Int = 0,
) {
    private val statusCode: Int? get() = status.trim().toIntOrNull()?.takeIf { it in 100..599 }
    private val delayMs: Long? get() = delay.trim().ifEmpty { "0" }.toLongOrNull()?.takeIf { it >= 0 }

    private val badHeader: PairRow?
        get() = responseHeaders.firstOrNull {
            it.name.isNotBlank() && !MockHeaderRules.isValid(it.name.trim(), it.value)
        }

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

            action == ActionKind.RESPOND && badHeader != null ->
                "Header \"${badHeader?.name?.trim()}\" needs a plain ASCII name and value"

            action == ActionKind.FAIL && failure == FailKind.CUSTOM && failureMessage.isBlank() ->
                "A custom failure needs a message"

            else -> null
        }

    val isValid: Boolean get() = problem == null

    /** "GET httpbin.org/get → 200"; null until there is a URL to show. */
    val summary: String?
        get() {
            val url = pattern.trim().removePrefix("https://").removePrefix("http://").ifEmpty { return null }
            val outcome = when (action) {
                ActionKind.RESPOND -> status.trim().ifEmpty { "?" }
                ActionKind.FAIL -> "fails"
                ActionKind.PASSTHROUGH -> "passes through"
            }
            return "$method $url → $outcome"
        }

    /** A lone Content-Type: application/json is what a new rule starts with, not something anyone set. */
    val hasCustomResponseHeaders: Boolean
        get() = responseHeaders.any { it.name.isNotBlank() } &&
            !(
                responseHeaders.size == 1 && responseHeaders[0].name.equals("Content-Type", ignoreCase = true) &&
                    responseHeaders[0].value == DEFAULT_CONTENT_TYPE
                )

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
                    headers = responseHeaders.filter {
                        it.name.isNotBlank()
                    }.map { MockHeader(it.name.trim(), it.value) },
                    body = body,
                    bodyEncoding = bodyEncoding,
                )

                ActionKind.FAIL -> MockRule.Action.Fail(failure, failureMessage.trim().ifEmpty { null })

                ActionKind.PASSTHROUGH -> MockRule.Action.Passthrough
            },
            delayMs = (delayMs ?: 0).coerceAtMost(MockRule.MAX_DELAY_MS),
        )
    }

    /** Body is left out, since the saved-state bundle is small. */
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
            .put("bodyNote", bodyNote ?: JSONObject.NULL)
            .toString()
    }

    companion object {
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
                bodyNote = if (json.isNull("bodyNote")) null else json.getString("bodyNote"),
            )
        } catch (_: Exception) {
            null
        }

        const val MAX_SAVED_BODY = 100_000

        /** A host-only prefix would match every call, so "/" or no path gets an exact URL. */
        internal fun callMatch(call: HttpExchange): Pair<MockMatchType, String> {
            val withoutQuery = call.url.substringBefore('#').substringBefore('?')
            return if (call.path.length > 1) MockMatchType.PREFIX to withoutQuery else MockMatchType.EXACT to call.url
        }

        const val ANY = "ANY"
        val METHODS = listOf(ANY, "GET", "POST", "PUT", "PATCH", "DELETE")
        private const val DEFAULT_CONTENT_TYPE = "application/json"

        fun from(rule: MockRule?, prefill: HttpExchange?): MockEditorDraft {
            var next = 0
            fun rows(pairs: List<Pair<String, String>>) = pairs.map { PairRow(next++, it.first, it.second) }
            if (rule != null) {
                val respond = rule.action as? MockRule.Action.Respond
                val fail = rule.action as? MockRule.Action.Fail
                val headers =
                    respond?.headers?.map { it.name to it.value } ?: listOf("Content-Type" to DEFAULT_CONTENT_TYPE)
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
            if (prefill == null) {
                return MockEditorDraft(
                    responseHeaders = rows(listOf("Content-Type" to DEFAULT_CONTENT_TYPE)),
                    nextRowKey = next,
                )
            }
            val (urlType, pattern) = callMatch(prefill)
            val failed = prefill.responseCode == null && prefill.error != null
            val headers = prefill.responseHeaders
                .filter { it.first.lowercase() !in UNSAFE_HEADERS && MockHeaderRules.isValid(it.first, it.second) }
                .ifEmpty { if (failed) emptyList() else listOf("Content-Type" to DEFAULT_CONTENT_TYPE) }
            val (encoding, body) = prefillBody(prefill.responseBody)
            return MockEditorDraft(
                name = "Mock ${prefill.path.take(40)}",
                method = prefill.method.uppercase(),
                urlType = urlType,
                pattern = pattern,
                action = if (failed) ActionKind.FAIL else ActionKind.RESPOND,
                status = (prefill.responseCode ?: 200).toString(),
                responseHeaders = rows(headers),
                bodyEncoding = encoding,
                body = body,
                failure = if (failed) failKindOf(prefill.error.orEmpty()) else FailKind.CONNECTION_LOST,
                failureMessage = if (failed) prefill.error.orEmpty().substringAfter(": ") else "",
                bodyNote = (prefill.responseBody as? HttpExchange.BodyCapture.Truncated)?.let {
                    "Body was cut at ${it.content.toByteArray().size / 1024} KB when captured"
                },
                nextRowKey = next,
            )
        }

        // The stored body is decoded and re-sized, so these would be wrong on a mock.
        private val UNSAFE_HEADERS =
            setOf("content-length", "transfer-encoding", "content-encoding", "connection", "keep-alive")

        private fun prefillBody(body: HttpExchange.BodyCapture): Pair<MockBodyEncoding, String> = when {
            body.textOrNull() != null -> MockBodyEncoding.UTF8 to body.textOrNull().orEmpty()

            body is HttpExchange.BodyCapture.Binary && body.reason == null && body.base64 != null ->
                MockBodyEncoding.BASE64 to body.base64.orEmpty()

            else -> MockBodyEncoding.UTF8 to ""
        }

        /** Error text is "SimpleName: message", as the interceptor records it. */
        private fun failKindOf(error: String): FailKind {
            val type = error.substringBefore(':')
            return when {
                type.contains("Timeout") -> FailKind.TIMEOUT

                type.contains("UnknownHost") || error.contains("resolve host") -> FailKind.DNS_FAILURE

                type.contains("ConnectException") || type.contains("NoRouteToHost") -> FailKind.CANNOT_CONNECT

                type.contains("SSL") || type.contains("Certificate") -> FailKind.TLS

                error.contains("Canceled", ignoreCase = true) || error.contains("Cancelled", ignoreCase = true) ->
                    FailKind.CANCELLED

                else -> FailKind.CONNECTION_LOST
            }
        }
    }
}
