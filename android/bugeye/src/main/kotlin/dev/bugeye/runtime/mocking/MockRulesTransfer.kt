package dev.bugeye.runtime.mocking

import dev.bugeye.runtime.persist.ReadNotes
import dev.bugeye.runtime.persist.SpecFile
import java.io.IOException
import java.io.InputStream
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Why a mock rules document could not be imported. [message] is shown as it is. */
internal sealed class MockImportError(override val message: String) : Exception(message) {
    /** Not JSON, not the `bugeye/mock-rules` format, or no `rules` list. */
    data object Unreadable : MockImportError("This is not a Bugeye mock rules document.")

    /** Written by a newer Bugeye than this one understands. */
    data class NewerVersion(val version: Int) :
        MockImportError("These rules were saved with a newer Bugeye (format version $version). Update Bugeye to import them.")

    /** Bigger than [MockRulesTransfer.MAX_IMPORT_BYTES]. */
    data object TooLarge : MockImportError("That file is too large to import (the limit is 5 MiB).")

    /** The file or clipboard could not be read. */
    data object UnreadableSource : MockImportError("Could not read that file.")
}

/** One rule in a document that was left out, and why. */
internal data class MockImportSkip(
    /** 1-based position in the document's `rules` list. */
    val position: Int,
    /** The rule's name when it had a readable one. */
    val name: String?,
    val reason: String,
) {
    val label: String get() = "#$position" + (name?.let { " “$it”" } ?: "") + ": $reason"
}

/** What importing a document added. */
internal data class MockImportSummary(
    val added: Int,
    /** Added rules that got a new id because theirs was already taken. */
    val renumbered: Int = 0,
    /** Names of the added rules, in document order. */
    val names: List<String> = emptyList(),
    /** Rules in the document that failed validation and were left out, with the reason for each. */
    val skips: List<MockImportSkip> = emptyList(),
) {
    val skipped: Int get() = skips.size

    val message: String
        get() = (if (added == 1) "Imported 1 rule" else "Imported $added rules") + if (skipped > 0) ", skipped $skipped invalid" else ""

    /** Whether the result needs a dialog: a single clean import is a status line, as on iOS. */
    val needsDialog: Boolean get() = skipped > 0 || renumbered > 0 || added > 1

    /** The dialog text: counts, the imported names, the reason for each skip, and a note when ids changed. */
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

    private fun listed(items: List<String>): String =
        items.take(LISTED_LIMIT).joinToString("\n") { "• $it" } +
            if (items.size > LISTED_LIMIT) "\n…and ${items.size - LISTED_LIMIT} more" else ""

    private companion object {
        const val LISTED_LIMIT = 8
    }
}

/** Reads and writes the `bugeye/mock-rules` document for sharing, by the same rules as the file on disk. */
internal object MockRulesTransfer {

    /** Documents bigger than this are refused before they are parsed. */
    const val MAX_IMPORT_BYTES = 5 * 1024 * 1024

    /**
     * The document for [rules]. A masked document hides secrets the way a masked session export does
     * (see [masked]); the rules on the device are untouched either way.
     */
    fun exportText(rules: List<MockRule>, masked: Boolean): String =
        SpecFile.encodeDocument(MockBook.FORMAT, MockBook.documentOf(if (masked) rules.map { it.masked() } else rules))

    /**
     * Everything [source] holds, up to the limit. Blocking: call off the main thread. The stream is
     * closed. One byte past the limit tells a file that is too big from one that just fits.
     */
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

    /** The valid rules in [data] and the entries left out with their reasons. */
    class Parsed(val rules: List<MockRule>, val skips: List<MockImportSkip>)

    /**
     * A bad rule costs only itself; a wrong format, a newer version or an oversized document fails the
     * whole import. Throws [MockImportError].
     */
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

/**
 * Validates [data] as a mock rules document and appends its valid rules. Each keeps its own `enabled`
 * state; an id already taken is replaced by a new one; the existing rules are never touched. Blocking
 * (it waits for the first load of the store): call off the main thread.
 */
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
