package dev.bugeye.runtime.crashes

import dev.bugeye.runtime.crashes.CrashEntry
import dev.bugeye.runtime.persist.FieldCap
import dev.bugeye.runtime.persist.SpecJson
import dev.bugeye.runtime.persist.UnknownContentException
import org.json.JSONObject

internal enum class CrashKind(val specName: String, val label: String) {
    UNCAUGHT("uncaught", "crashed the app"),
    CRASH("crash", "crashed the app (reported on a later launch)"),
    HANDLED_ERROR("handledError", "handled error, app kept running"),
    BREADCRUMB("breadcrumb", "breadcrumb"),
    HANG("hang", "froze the app"),
    ABNORMAL_EXIT("abnormalExit", "app died in the foreground"),
    DIAGNOSTIC("diagnostic", "reported by the system"),
    ;

    /** Records that the app actually died. Eviction keeps these over everything else. */
    val isFatal: Boolean get() = this == UNCAUGHT || this == CRASH || this == ABNORMAL_EXIT

    companion object {
        fun fromSpecName(name: String): CrashKind? = entries.firstOrNull { it.specName == name }
    }
}

/** Only a suppressed outcome is stored, as `details.outcome`. The rest derives from [kind]. */
internal data class CrashRecord(
    val kind: CrashKind,
    val type: String,
    val message: String?,
    val stackTrace: String?,
    val threadName: String?,
    val details: Map<String, String> = emptyMap(),
    val id: String = SpecJson.newId(),
    val timestampMillis: Long = System.currentTimeMillis(),
) {
    val isFatal: Boolean get() = kind.isFatal

    val isSuppressed: Boolean get() = details[OUTCOME_KEY] == SUPPRESSED

    val outcomeLabel: String get() = if (isSuppressed) "suppressed" else kind.label

    fun capped(): CrashRecord = copy(
        message = FieldCap.truncateOrNull(message, FieldCap.MESSAGE),
        stackTrace = FieldCap.truncateOrNull(stackTrace, FieldCap.STACK_TRACE),
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("timestamp", timestampMillis)
        put("kind", kind.specName)
        put("type", type)
        message?.let { put("message", it) }
        stackTrace?.let { put("stackTrace", it) }
        threadName?.let { put("thread", it) }
        if (details.isNotEmpty()) put("details", SpecJson.jsonStringMap(details))
    }

    companion object {
        const val OUTCOME_KEY = "outcome"
        const val SUPPRESSED = "suppressed"

        /** An unknown `kind` throws [UnknownContentException]. Any other broken rule skips the record. */
        fun fromJson(json: JSONObject): CrashRecord {
            val id = SpecJson.id(json, "id")
            val timestamp = SpecJson.instant(json, "timestamp")
            val kindName = SpecJson.string(json, "kind")
            val type = SpecJson.string(json, "type")
            val message = SpecJson.optString(json, "message")
            val stackTrace = SpecJson.optString(json, "stackTrace")
            val thread = SpecJson.optString(json, "thread")
            val details = SpecJson.stringMap(json, "details")
            // Checked last: a well-formed record with a newer kind is kept, any other malformed one is corrupt.
            val kind = CrashKind.fromSpecName(kindName) ?: throw UnknownContentException("unknown kind")
            return CrashRecord(
                id = id,
                timestampMillis = timestamp,
                kind = kind,
                type = type,
                message = message,
                stackTrace = stackTrace,
                threadName = thread,
                details = details,
            )
        }

        fun of(entry: CrashEntry): CrashRecord = CrashRecord(
            kind = when (entry.kind) {
                CrashEntry.Kind.UNCAUGHT -> CrashKind.UNCAUGHT
                CrashEntry.Kind.HANDLED -> CrashKind.HANDLED_ERROR
                CrashEntry.Kind.BREADCRUMB -> CrashKind.BREADCRUMB
            },
            type = entry.type,
            message = entry.message,
            stackTrace = entry.stackTrace,
            threadName = entry.threadName,
            details = if (entry.outcome ==
                CrashEntry.Outcome.SUPPRESSED
            ) {
                mapOf(OUTCOME_KEY to SUPPRESSED)
            } else {
                emptyMap()
            },
            timestampMillis = entry.timestampMillis,
        )
    }
}
