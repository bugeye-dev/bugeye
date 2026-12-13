package dev.bugeye.runtime.bridge

import dev.bugeye.runtime.mocking.MockBook
import dev.bugeye.runtime.mocking.MockMatchType
import dev.bugeye.runtime.mocking.MockRule
import dev.bugeye.runtime.mocking.masked
import dev.bugeye.runtime.persist.SpecFormatException
import dev.bugeye.runtime.persist.SpecJson
import dev.bugeye.runtime.persist.UnknownContentException
import dev.bugeye.runtime.privacy.Redactor
import java.util.Locale
import org.json.JSONException
import org.json.JSONObject

/**
 * The only changes the bridge can make: switch a flag, add, enable, disable or delete a mock rule.
 * Each is recorded in the audit with what undoes it.
 */
internal class BridgeWrites(private val sources: BridgeSources, private val audit: BridgeAudit) {

    fun setFlag(key: String, body: ByteArray, client: String): BridgeResponse {
        if (audit.full) return auditFull()
        val enabled = enabledOf(body) ?: return bad("Send {\"enabled\": true} or {\"enabled\": false}.")
        val flag = sources.flags.registered.value.firstOrNull { it.key == key }
            ?: return notFound("There is no flag \"$key\".")
        val before = sources.flags.overrides.value[key]
        sources.flags.set(key, enabled)
        audit.record(
            client,
            AuditEntry.Action.SET_FLAG,
            key,
            "${flag.title} ${if (enabled) "on" else "off"}",
            Undo.Flag(key, before),
        )
        return BridgeResponse.json(200, BridgeReads.flagJson(sources.flags, flag))
    }

    fun addMock(body: ByteArray, client: String): BridgeResponse {
        if (audit.full) return auditFull()
        val json = parse(body) ?: return bad("The body must be a JSON object, one mock rule.")
        val rule = try {
            if (!json.has("id")) json.put("id", SpecJson.newId())
            MockRule.fromJson(json).copy(source = SOURCE)
        } catch (error: SpecFormatException) {
            return bad("Not a valid mock rule: ${error.message}.")
        } catch (_: UnknownContentException) {
            return bad("The rule uses a match type, encoding or action this build does not know.")
        } catch (_: JSONException) {
            return bad("Not a valid mock rule.")
        }
        problem(rule)?.let { return bad(it) }
        if (sources.mocks.findById(rule.id) != null) return bad("A rule with this id already exists.")
        if (sources.mocks.rules.value.count { it.source == SOURCE } >= MAX_BRIDGE_RULES) {
            return bad("The bridge may hold at most $MAX_BRIDGE_RULES rules; delete some first.")
        }
        sources.mocks.upsert(rule)
        audit.record(
            client,
            AuditEntry.Action.ADD_MOCK,
            rule.id,
            "Added rule \"${rule.name}\"",
            Undo.RemoveRule(rule.id),
        )
        return BridgeResponse.json(201, rule.masked().toJson())
    }

    fun setMockEnabled(id: String, body: ByteArray, client: String): BridgeResponse {
        if (audit.full) return auditFull()
        val enabled = enabledOf(body) ?: return bad("Send {\"enabled\": true} or {\"enabled\": false}.")
        val rule = sources.mocks.findById(id.lowercase(Locale.ROOT)) ?: return notFound("There is no such rule.")
        sources.mocks.setEnabled(rule.id, enabled)
        audit.record(
            client,
            if (enabled) AuditEntry.Action.ENABLE_MOCK else AuditEntry.Action.DISABLE_MOCK,
            rule.id,
            "${if (enabled) "Enabled" else "Disabled"} rule \"${rule.name}\"",
            Undo.RuleEnabled(rule.id, rule.enabled),
        )
        return BridgeResponse.json(200, rule.copy(enabled = enabled).masked().toJson())
    }

    fun deleteMock(id: String, client: String): BridgeResponse {
        if (audit.full) return auditFull()
        val removed: MockBook.Deleted = sources.mocks.delete(id.lowercase(Locale.ROOT))
            ?: return notFound("There is no such rule.")
        audit.record(
            client,
            AuditEntry.Action.DELETE_MOCK,
            removed.rule.id,
            "Deleted rule \"${removed.rule.name}\"",
            Undo.RestoreRule(removed.rule, removed.index),
        )
        return BridgeResponse.json(200, removed.rule.masked().toJson())
    }

    private fun problem(rule: MockRule): String? {
        if (rule.name.length > MAX_NAME) return "The rule name is over $MAX_NAME characters."
        val url = rule.match.url
        if (url.type == MockMatchType.REGEX) {
            if (url.value.length > MockRule.MAX_PATTERN_LENGTH) return "The pattern is too long."
            if (!MockRule.isValidRegex(url.value)) return "The pattern is not a valid regular expression."
        }
        if (url.value.isEmpty()) return "The URL to match is empty."
        // Bridge rules see masked values, so a condition on a secret's name could never match.
        (rule.match.query + rule.match.headers).firstOrNull { Redactor.isSensitiveName(it.name) }?.let {
            return "A rule cannot match on \"${it.name}\": its value is masked."
        }
        return null
    }

    private fun parse(body: ByteArray): JSONObject? = try {
        JSONObject(String(body, Charsets.UTF_8))
    } catch (_: JSONException) {
        null
    }

    private fun enabledOf(body: ByteArray): Boolean? = parse(body)?.opt("enabled") as? Boolean

    private fun auditFull() =
        BridgeResponse.error(429, "audit_full", "The AI change list is full; revert and clear it on the device first.")

    private fun bad(message: String) = BridgeResponse.error(400, "bad_request", message)

    private fun notFound(message: String) = BridgeResponse.error(404, "not_found", message)

    companion object {
        const val SOURCE = MockRule.SOURCE_BRIDGE
        const val MAX_BRIDGE_RULES = 50
        const val MAX_NAME = 200
    }
}
