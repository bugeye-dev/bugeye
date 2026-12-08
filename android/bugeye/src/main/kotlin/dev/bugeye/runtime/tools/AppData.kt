package dev.bugeye.runtime.tools

import dev.bugeye.runtime.privacy.Redactor
import dev.bugeye.tools.ChoiceTool
import dev.bugeye.tools.InfoTool
import dev.bugeye.tools.SessionDataTool
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject

/** `app-data.json`: info values, choices and session data as read at export time, already masked. */
internal class AppDataSnapshot(val info: List<Entry>, val choices: List<Entry>, val data: List<DataEntry>) {

    class Entry(
        val id: String,
        val section: String,
        val title: String,
        val value: String?,
        val masked: Boolean = false,
        val error: String? = null,
    )

    class DataEntry(
        val id: String,
        val title: String,
        val contentType: String,
        val body: String?,
        val error: String? = null,
    )

    fun document(): JSONObject = JSONObject()
        .put("info", JSONArray(info.map { it.json() }))
        .put("choices", JSONArray(choices.map { it.json() }))
        .put("data", JSONArray(data.map { it.json() }))

    private fun Entry.json() = JSONObject()
        .put("id", id)
        .put("section", section)
        .put("title", title)
        .put("value", value ?: JSONObject.NULL)
        .apply {
            if (masked) put("masked", true)
            error?.let { put("error", it) }
        }

    private fun DataEntry.json() = JSONObject()
        .put("id", id)
        .put("title", title)
        .put("contentType", contentType)
        .put("body", body ?: JSONObject.NULL)
        .apply { error?.let { put("error", it) } }
}

internal object AppData {
    const val FILE_NAME = "app-data.json"
    const val FORMAT = "bugeye/app-data"
    const val MAX_DATA_BYTES = 256 * 1024

    /**
     * Reads what the export holds, each value within 2 s and all at once; null when nothing exportable is
     * registered. A value that will be masked is never read, so secrets don't leave the app's code at all.
     */
    suspend fun collect(board: ToolBoard, runner: ToolRunner, masked: Boolean): AppDataSnapshot? {
        val infos = board.all<InfoTool>()
        val choices = board.all<ChoiceTool>()
        val data = board.all<SessionDataTool>()
        if (infos.isEmpty() && choices.isEmpty() && data.isEmpty()) return null
        return coroutineScope {
            val info = infos.map { async { infoEntry(it, runner, masked) } }
            val picked = choices.map { async { choiceEntry(it, runner) } }
            val bodies = data.map { async { dataEntry(it, runner, masked) } }
            AppDataSnapshot(info.awaitAll(), picked.awaitAll(), bodies.awaitAll().filterNotNull())
        }
    }

    /** Secret infos always mask; a sensitive id or title masks only in a masked export. */
    fun masks(info: InfoTool, masked: Boolean): Boolean =
        info.secret || (masked && (Redactor.isSensitiveName(info.id) || Redactor.isSensitiveName(info.title)))

    private suspend fun infoEntry(info: InfoTool, runner: ToolRunner, masked: Boolean): AppDataSnapshot.Entry {
        if (masks(info, masked)) {
            return AppDataSnapshot.Entry(info.id, info.section, info.title, Redactor.MASK, masked = true)
        }
        val (value, error) = valueOf(runner.run(ToolRunner.VALUE_LIMIT_MS) { info.value.read() })
        return AppDataSnapshot.Entry(info.id, info.section, info.title, value, error = error)
    }

    private suspend fun choiceEntry(choice: ChoiceTool, runner: ToolRunner): AppDataSnapshot.Entry {
        val (value, error) = valueOf(runner.run(ToolRunner.VALUE_LIMIT_MS) { choice.current.read() })
        return AppDataSnapshot.Entry(choice.id, choice.section, choice.title, value, error = error)
    }

    private suspend fun dataEntry(
        data: SessionDataTool,
        runner: ToolRunner,
        masked: Boolean,
    ): AppDataSnapshot.DataEntry? {
        val (body, error) = valueOf(runner.run(ToolRunner.VALUE_LIMIT_MS) { data.data.read() })
        if (error != null) return AppDataSnapshot.DataEntry(data.id, data.title, data.contentType, null, error)
        if (body == null) return null
        if (utf8Length(body) > MAX_DATA_BYTES) {
            return AppDataSnapshot.DataEntry(data.id, data.title, data.contentType, null, "too-large")
        }
        val shown = if (masked) Redactor.maskBody(body, data.contentType) else body
        return AppDataSnapshot.DataEntry(data.id, data.title, data.contentType, shown)
    }

    private fun valueOf(outcome: Outcome<String?>): Pair<String?, String?> = when (outcome) {
        is Outcome.Done -> outcome.value to null
        is Outcome.Failed -> null to "failed"
        Outcome.TimedOut -> null to "timeout"
    }

    /** Counted without encoding, so a huge value costs no copy. */
    fun utf8Length(text: String): Int {
        var bytes = 0
        var index = 0
        while (index < text.length) {
            val c = text[index]
            bytes += when {
                c.code < 0x80 -> 1

                c.code < 0x800 -> 2

                Character.isHighSurrogate(
                    c,
                ) && index + 1 < text.length && Character.isLowSurrogate(text[index + 1]) -> {
                    index++
                    4
                }

                else -> 3
            }
            index++
        }
        return bytes
    }
}
