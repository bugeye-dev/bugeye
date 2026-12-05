package dev.bugeye.runtime.mocking

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import dev.bugeye.mocking.MockOutcome

/**
 * Persisted mock rules, stored as JSON in SharedPreferences.
 *
 * Rules must survive process death (that is the whole point of sitting in a mocked state while
 * using the app), but they are also read on every single request, so the authoritative copy is
 * kept in memory and only written through to disk on mutation.
 */
internal class MockBook(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    private val _rules = MutableStateFlow(load())
    val rules: StateFlow<List<MockRule>> = _rules.asStateFlow()

    /**
     * Hot path: called from OkHttp threads for every request. Reads the in-memory snapshot only —
     * never touches disk.
     */
    fun resolve(method: String, url: String): MockOutcome? {
        val rule = _rules.value.firstOrNull { it.matches(method, url) } ?: return null
        val failure = rule.failWithError
        return if (failure != null) {
            MockOutcome.Fail(failure, rule.delayMillis)
        } else {
            MockOutcome.Respond(
                code = rule.responseCode,
                body = rule.responseBody,
                contentType = rule.contentType,
                delayMillis = rule.delayMillis,
            )
        }
    }

    fun upsert(rule: MockRule) {
        val existing = _rules.value
        val index = existing.indexOfFirst { it.id == rule.id }
        val updated = if (index >= 0) {
            existing.toMutableList().also { it[index] = rule }
        } else {
            existing + rule
        }
        persist(updated)
    }

    fun delete(id: String) {
        persist(_rules.value.filterNot { it.id == id })
    }

    fun setEnabled(id: String, enabled: Boolean) {
        persist(_rules.value.map { if (it.id == id) it.copy(enabled = enabled) else it })
    }

    fun findById(id: String): MockRule? = _rules.value.firstOrNull { it.id == id }

    private fun persist(rules: List<MockRule>) {
        _rules.value = rules
        val array = JSONArray()
        rules.forEach { array.put(it.toJson()) }
        prefs.edit { putString(KEY_RULES, array.toString()) }
    }

    private fun load(): List<MockRule> {
        val raw = prefs.getString(KEY_RULES, null) ?: return emptyList()
        // Corrupt or outdated stored JSON must not stop the tools from opening.
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                runCatching { array.getJSONObject(i).toMockRule() }.getOrNull()
            }
        }.getOrDefault(emptyList())
    }

    private fun MockRule.toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("label", label)
        put("enabled", enabled)
        put("method", method ?: JSONObject.NULL)
        put("matchType", matchType.name)
        put("pattern", pattern)
        put("responseCode", responseCode)
        put("responseBody", responseBody)
        put("contentType", contentType)
        put("delayMillis", delayMillis)
        put("failWithError", failWithError ?: JSONObject.NULL)
    }

    private fun JSONObject.toMockRule(): MockRule = MockRule(
        id = getString("id"),
        label = optString("label"),
        enabled = optBoolean("enabled", true),
        method = if (isNull("method")) null else optString("method"),
        matchType = runCatching { MockRule.MatchType.valueOf(getString("matchType")) }
            .getOrDefault(MockRule.MatchType.CONTAINS),
        pattern = optString("pattern"),
        responseCode = optInt("responseCode", 200),
        responseBody = optString("responseBody"),
        contentType = optString("contentType").ifBlank { MockRule.DEFAULT_CONTENT_TYPE },
        delayMillis = optLong("delayMillis", 0L),
        failWithError = if (isNull("failWithError")) null else optString("failWithError"),
    )

    private companion object {
        const val PREFS_FILE = "bugeye_mocks"
        const val KEY_RULES = "rules"
    }
}
