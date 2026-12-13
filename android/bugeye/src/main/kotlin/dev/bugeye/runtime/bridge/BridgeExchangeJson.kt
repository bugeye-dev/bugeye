package dev.bugeye.runtime.bridge

import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture
import dev.bugeye.runtime.export.HarExporter
import dev.bugeye.runtime.network.reasonPhrase
import dev.bugeye.runtime.persist.FieldCap
import dev.bugeye.runtime.privacy.FreeText
import dev.bugeye.runtime.privacy.Redactor
import org.json.JSONArray
import org.json.JSONObject

/** The spec `exchange` shape, masked by [Redactor] before anything is written. */
internal object BridgeExchangeJson {

    const val BODY_CAP_BYTES = 256 * 1024

    fun id(exchange: HttpExchange): String = HarExporter.exchangeId(exchange.id)

    fun summary(masked: HttpExchange): JSONObject = JSONObject()
        .put("id", id(masked))
        .put("method", masked.method)
        .put("url", masked.url)
        .put("status", masked.responseCode ?: JSONObject.NULL)
        .put("durationMs", masked.durationMillis)
        .put("mocked", masked.isMocked)
        .put("timestamp", masked.startedAtMillis)

    /** [raw] is masked here, so a caller cannot forget. */
    fun exchange(raw: HttpExchange): JSONObject {
        val masked = Redactor.mask(raw)
        val state = masked.state
        val json = JSONObject()
            .put("id", id(masked))
            .put("startedAt", masked.startedAtMillis)
            .put("state", state.specName)
        if (state != HttpExchange.State.IN_FLIGHT) {
            json.put("durationMs", maxOf(0L, masked.durationMillis))
            if (state == HttpExchange.State.COMPLETED) {
                json.put("timeToHeadersMs", maxOf(0L, masked.timeToHeadersMillis))
            }
        }
        json.put(
            "request",
            JSONObject()
                .put("method", masked.method)
                .put("url", masked.url)
                .put("headers", headers(masked.requestHeaders))
                .put("body", body(masked.requestBody)),
        )
        if (state == HttpExchange.State.COMPLETED) {
            json.put(
                "response",
                JSONObject()
                    .put("status", masked.responseCode ?: 0)
                    .put("statusText", masked.reasonPhrase().orEmpty())
                    .put("headers", headers(masked.responseHeaders))
                    .put("body", body(masked.responseBody)),
            )
        }
        if (state == HttpExchange.State.FAILED) {
            json.put("error", FreeText.mask(masked.error ?: "Failed"))
        }
        masked.mock?.let { mock ->
            json.put(
                "mock",
                JSONObject().put("ruleId", mock.ruleId).put("ruleName", mock.ruleName)
                    .put("action", mock.action.specName).put("delayMs", mock.delayMillis),
            )
        }
        if (masked.redirectHop) json.put("redirectHop", true)
        return json
    }

    private fun headers(list: List<Pair<String, String>>) = JSONArray().also { array ->
        list.forEach { (name, value) -> array.put(JSONObject().put("name", name).put("value", value)) }
    }

    private fun body(body: BodyCapture): JSONObject {
        val json = HarExporter.bodyState(body)
        when (body) {
            is BodyCapture.Captured -> text(json, body.content)

            is BodyCapture.Truncated -> text(json, body.content)

            is BodyCapture.Incomplete -> text(json, body.content)

            is BodyCapture.Binary -> body.base64?.let { encoded ->
                // Cut on a four-character boundary so what is left still decodes.
                val kept = encoded.length > BODY_CAP_BYTES
                json.put("text", if (kept) encoded.substring(0, BODY_CAP_BYTES / 4 * 4) else encoded)
                json.put("encoding", "base64")
                if (kept) json.put("truncated", true)
            }

            else -> Unit
        }
        return json
    }

    private fun text(json: JSONObject, content: String) {
        val cut = FieldCap.utf8Length(content) > BODY_CAP_BYTES
        json.put("text", if (cut) FieldCap.truncate(content, BODY_CAP_BYTES) else content)
        if (cut) json.put("state", "truncated").put("truncated", true)
    }
}
