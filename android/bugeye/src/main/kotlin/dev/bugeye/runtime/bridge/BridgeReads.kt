package dev.bugeye.runtime.bridge

import dev.bugeye.flags.Flag
import dev.bugeye.runtime.crashes.CrashRecord
import dev.bugeye.runtime.events.EventJson
import dev.bugeye.runtime.export.ExportFiles
import dev.bugeye.runtime.export.SessionExportOptions
import dev.bugeye.runtime.export.SessionExporter
import dev.bugeye.runtime.flags.FlagBoard
import dev.bugeye.runtime.mocking.masked
import dev.bugeye.runtime.network.CallFilter
import dev.bugeye.runtime.network.matches
import dev.bugeye.runtime.network.matchesQuery
import dev.bugeye.runtime.persist.SpecJson
import dev.bugeye.runtime.privacy.FreeText
import dev.bugeye.runtime.privacy.Redactor
import org.json.JSONArray
import org.json.JSONObject

/** The read endpoints. Every body that leaves here has been through [Redactor]. */
internal class BridgeReads(private val sources: BridgeSources) {

    fun network(query: Map<String, String>): BridgeResponse {
        val limit = limitOf(query) ?: return badNumber("limit")
        val since = sinceOf(query) ?: return badNumber("since")
        val filter = when (val name = query["status"]) {
            null -> CallFilter.ALL
            "failed" -> CallFilter.FAILED
            "slow" -> CallFilter.SLOW
            "mocked" -> CallFilter.MOCKED
            else -> return bad("status must be failed, slow or mocked, not \"$name\".")
        }
        val needle = query["q"].orEmpty()
        // Masked before matching, so a search cannot be used to test guesses at a secret.
        val found = sources.traffic.exchanges.value.asSequence()
            .filter { it.startedAtMillis > since && it.matches(filter) }
            .map { Redactor.mask(it) }
            .filter { it.matchesQuery(needle) }
            .take(limit)
            .map(BridgeExchangeJson::summary)
        return list(found.toList())
    }

    fun call(id: String): BridgeResponse {
        val exchange = sources.traffic.exchanges.value.firstOrNull { BridgeExchangeJson.id(it) == id.lowercase() }
            ?: return notFound("There is no such call.")
        return BridgeResponse.json(200, BridgeExchangeJson.exchange(exchange).put("untrusted", true))
    }

    fun events(query: Map<String, String>): BridgeResponse {
        val limit = limitOf(query) ?: return badNumber("limit")
        val since = sinceOf(query) ?: return badNumber("since")
        val needle = query["q"].orEmpty().trim()
        val found = sources.events.events.value.asSequence()
            .filter { it.timestampMillis > since }
            // Matched on what would be sent, so a search cannot probe masked values.
            .map { EventJson.event(it, masked = true) to it }
            .filter { (json, entry) -> needle.isEmpty() || matches(json, entry.name, needle) }
            .take(limit)
            .map { it.first }
        return list(found.toList())
    }

    fun crashes(query: Map<String, String>): BridgeResponse {
        val limit = limitOf(query) ?: return badNumber("limit")
        return list(sources.crashes.records.value.take(limit).map(::crash))
    }

    fun flags(): BridgeResponse = list(sources.flags.registered.value.map { flagJson(sources.flags, it) })

    fun mocks(): BridgeResponse = list(sources.mocks.rules.value.map { it.masked().toJson() })

    fun session(): BridgeResponse {
        val directory = sources.exportDir()
        val exporter = SessionExporter(sources.app(), sources.device(), directory)
        // Never with secrets: the option does not exist on this path.
        val file = try {
            exporter.export(sources.snapshot(), SessionExportOptions(includeSecrets = false, maskFreeText = true))
        } catch (_: java.io.IOException) {
            return BridgeResponse.error(500, "internal_error", "The session file could not be built.")
        }
        return BridgeResponse(
            200,
            "application/zip",
            file = file,
            headers = mapOf("Content-Disposition" to "attachment; filename=\"${file.name}\""),
            cleanup = { ExportFiles.discard(file, directory) },
        )
    }

    private fun crash(record: CrashRecord): JSONObject {
        val json = record.toJson()
        json.optString("message").takeIf { json.has("message") }?.let { json.put("message", FreeText.mask(it)) }
        json.optString("stackTrace").takeIf { json.has("stackTrace") }
            ?.let { json.put("stackTrace", FreeText.mask(it)) }
        json.optJSONObject("details")?.let { details ->
            for (key in details.keys().asSequence().toList()) {
                details.put(
                    key,
                    if (Redactor.isSensitiveName(key)) Redactor.MASK else FreeText.mask(details.getString(key)),
                )
            }
        }
        return json
    }

    private fun matches(json: JSONObject, name: String, needle: String): Boolean =
        name.contains(needle, ignoreCase = true) || SpecJson.text(json).contains(needle, ignoreCase = true)

    private fun list(items: List<JSONObject>) = BridgeResponse.json(
        200,
        JSONObject().put("items", JSONArray().also { array -> items.forEach(array::put) }).put("untrusted", true),
    )

    private fun limitOf(query: Map<String, String>): Int? {
        val text = query["limit"] ?: return DEFAULT_LIMIT
        return text.toIntOrNull()?.takeIf { it >= 1 }?.coerceAtMost(MAX_LIMIT)
    }

    private fun sinceOf(query: Map<String, String>): Long? {
        val text = query["since"] ?: return Long.MIN_VALUE
        return text.toLongOrNull()
    }

    private fun badNumber(name: String) =
        bad("$name must be a whole number${if (name == "limit") " of 1 or more" else ""}.")

    private fun bad(message: String) = BridgeResponse.error(400, "bad_request", message)

    private fun notFound(message: String) = BridgeResponse.error(404, "not_found", message)

    companion object {
        /** A flag definition with its current value. */
        fun flagJson(board: FlagBoard, flag: Flag): JSONObject =
            JSONObject().put("key", flag.key).put("title", flag.title)
                .apply { if (flag.summary.isNotBlank()) put("description", flag.summary) }
                .put("defaultValue", flag.defaultEnabled)
                .put("enabled", board.isEnabled(flag))

        const val DEFAULT_LIMIT = 50
        const val MAX_LIMIT = 200
    }
}
