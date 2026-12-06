package dev.bugeye.runtime.mocking

import dev.bugeye.runtime.core.counted
import dev.bugeye.runtime.persist.ReadNotes
import dev.bugeye.runtime.persist.SpecFile
import java.io.IOException
import java.io.InputStream
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal sealed class MockImportError(override val message: String) : Exception(message) {
    data object Unreadable : MockImportError("This is not a Bugeye mock rules document.")

    data class NewerVersion(val version: Int) :
        MockImportError(
            "These rules were saved with a newer Bugeye (format version $version). Update Bugeye to import them.",
        )

    data object TooLarge : MockImportError("That file is too large to import (the limit is 5 MiB).")

    data object UnreadableSource : MockImportError("Could not read that file.")
}

internal data class MockImportSkip(val position: Int, val name: String?, val reason: String) {
    val label: String get() = "#$position" + (name?.let { " “$it”" } ?: "") + ": $reason"
}

internal data class MockImportSummary(
    val added: Int,
    val renumbered: Int = 0,
    val names: List<String> = emptyList(),
    val skips: List<MockImportSkip> = emptyList(),
) {
    val skipped: Int get() = skips.size

    val message: String
        get() = "Imported ${counted(added, "rule")}" +
            if (skipped > 0) ", skipped $skipped invalid" else ""

    val needsDialog: Boolean get() = skipped > 0 || renumbered > 0 || added > 1

    val detail: String
        get() {
            val lines = mutableListOf("$message.")
            if (names.isNotEmpty()) {
                lines += listed(names.map { it.ifEmpty { "(unnamed rule)" } })
            }
            if (skips.isNotEmpty()) lines += "Skipped:\n" + listed(skips.map { it.label })
            if (renumbered > 0) {
                lines += if (renumbered == 1) {
                    "1 rule got a new id because its id was already in use."
                } else {
                    "$renumbered rules got new ids because their ids were already in use."
                }
            }
            return lines.joinToString("\n\n")
        }

    private fun listed(items: List<String>): String = items.take(LISTED_LIMIT).joinToString("\n") { "• $it" } +
        if (items.size > LISTED_LIMIT) "\n…and ${items.size - LISTED_LIMIT} more" else ""

    private companion object {
        const val LISTED_LIMIT = 8
    }
}

internal object MockRulesTransfer {

    const val MAX_IMPORT_BYTES = 5 * 1024 * 1024

    fun exportText(rules: List<MockRule>, masked: Boolean): String =
        SpecFile.encodeDocument(MockBook.FORMAT, MockBook.documentOf(if (masked) rules.map { it.masked() } else rules))

    /** Blocking. Reads one byte past the limit to tell too big from just fits. */
    fun read(source: InputStream): ByteArray = try {
        source.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                out.write(buffer, 0, count)
                if (out.size() > MAX_IMPORT_BYTES) throw MockImportError.TooLarge
            }
            out.toByteArray()
        }
    } catch (_: IOException) {
        throw MockImportError.UnreadableSource
    }

    class Parsed(val rules: List<MockRule>, val skips: List<MockImportSkip>)

    fun parse(data: ByteArray): Parsed {
        if (data.size > MAX_IMPORT_BYTES) throw MockImportError.TooLarge
        val root = try {
            JSONObject(String(data, Charsets.UTF_8))
        } catch (_: JSONException) {
            throw MockImportError.Unreadable
        }
        val version = versionOf(root.opt("version"))
        val list = root.opt("rules") as? JSONArray
        if (root.opt("format") != MockBook.FORMAT || version == null || list == null) throw MockImportError.Unreadable
        if (version > SpecFile.SUPPORTED_VERSION) throw MockImportError.NewerVersion(version)

        val rules = mutableListOf<MockRule>()
        val skips = mutableListOf<MockImportSkip>()
        for (index in 0 until list.length()) {
            val element = list.opt(index) as? JSONObject
            if (element == null) {
                skips += MockImportSkip(index + 1, null, "not an object")
                continue
            }
            try {
                rules += MockRule.fromJson(element, ReadNotes())
            } catch (error: Exception) {
                val name = (element.opt("name") as? String)?.takeIf { it.isNotEmpty() }
                skips += MockImportSkip(index + 1, name, error.message?.takeIf { it.isNotBlank() } ?: "invalid rule")
            }
        }
        return Parsed(rules, skips)
    }

    private fun versionOf(value: Any?): Int? {
        val number = when (value) {
            is Int -> value.toLong()
            is Long -> value
            is Double -> if (value == Math.rint(value) && !value.isInfinite()) value.toLong() else return null
            else -> return null
        }
        return if (number in 1..Int.MAX_VALUE) number.toInt() else null
    }
}

/** Blocks on the first store load, so call it off the main thread. */
internal fun MockBook.importDocument(data: ByteArray): MockImportSummary {
    val parsed = MockRulesTransfer.parse(data)
    val renumbered = append(parsed.rules)
    return MockImportSummary(
        added = parsed.rules.size,
        renumbered = renumbered,
        names = parsed.rules.map { it.name },
        skips = parsed.skips,
    )
}
