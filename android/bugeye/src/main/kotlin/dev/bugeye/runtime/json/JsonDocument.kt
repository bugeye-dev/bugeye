package dev.bugeye.runtime.json

import androidx.compose.runtime.Immutable
import dev.bugeye.runtime.persist.FieldCap

/**
 * Text prepared once for the JSON views: rows to draw lazily, a depth per row and colour runs.
 *
 * Immutable once built, so it is built off the main thread and shared freely.
 */
@Immutable
internal class JsonDocument private constructor(
    /** Formatted JSON, drawn with guides and colours; otherwise text shown as received. */
    val isJson: Boolean,
    /** The quiet line above text shown as received, if any. */
    val note: String?,
    /** Row contents without their indent. */
    val text: String,
    lineStarts: IntArray,
    lineEnds: IntArray,
    depths: IntArray,
    val spans: JsonSpans,
    /** The text as it came in. */
    val received: String,
) {
    private val rowStarts: IntArray
    private val rowEnds: IntArray
    private val rowDepths: IntArray
    private val rowContinues: BooleanArray

    init {
        val starts = IntBuilder(lineStarts.size)
        val ends = IntBuilder(lineStarts.size)
        val rowDepthList = IntBuilder(lineStarts.size)
        val continues = IntBuilder(lineStarts.size)
        for (line in lineStarts.indices) {
            var start = lineStarts[line]
            val end = lineEnds[line]
            var first = true
            do {
                val cut = if (end - start > MAX_ROW_CHARS) cut(text, start, end) else end
                starts.add(start)
                ends.add(cut)
                rowDepthList.add(depths[line])
                continues.add(if (first) 0 else 1)
                first = false
                start = cut
            } while (start < end)
        }
        rowStarts = starts.build()
        rowEnds = ends.build()
        rowDepths = rowDepthList.build()
        rowContinues = continues.build().let { flags -> BooleanArray(flags.size) { flags[it] == 1 } }
    }

    val rowCount: Int get() = rowStarts.size

    fun rowStart(row: Int): Int = rowStarts[row]

    fun rowEnd(row: Int): Int = rowEnds[row]

    fun rowDepth(row: Int): Int = rowDepths[row]

    /** True where a row carries on the line above it. */
    fun rowContinues(row: Int): Boolean = rowContinues[row]

    fun isFor(text: String): Boolean = received == text

    /** What Copy puts on the clipboard: the formatted text with its indent, or the text as received. */
    val copyText: String by lazy {
        if (!isJson) return@lazy received
        val out = StringBuilder(text.length + rowCount * 4)
        for (row in 0 until rowCount) {
            if (!rowContinues[row]) {
                if (row > 0) out.append('\n')
                repeat(rowDepths[row] * 2) { out.append(' ') }
            }
            out.append(text, rowStarts[row], rowEnds[row])
        }
        out.toString()
    }

    /** [text] with each character case-folded on its own, so offsets still line up. */
    val folded: String by lazy { JsonSearch.fold(text) }

    /** The row holding offset [containing], by binary search. */
    fun row(containing: Int): Int {
        var low = 0
        var high = rowCount - 1
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (rowStarts[mid] <= containing) low = mid else high = mid - 1
        }
        return low
    }

    companion object {
        const val NOT_VALID_NOTE = "Not valid JSON, shown as received"
        const val TOO_DEEP_NOTE = "Nested too deeply to format, shown as received"

        /** Longer lines are drawn as several rows, so no single text layout gets huge. */
        const val MAX_ROW_CHARS = 1_024

        /** Smaller texts are prepared on the spot and never show a loader. */
        const val INSTANT_CHARS = 16_384

        /** Prepares [text]. Slow for big bodies: call it off the main thread. */
        fun make(text: String): JsonDocument = when (val outcome = JsonFormatter.format(text)) {
            is JsonOutcome.Formatted -> {
                val lines = outcome.lines
                JsonDocument(
                    isJson = true,
                    note = null,
                    text = lines.text,
                    lineStarts = lines.lineStarts,
                    lineEnds = IntArray(lines.lineCount) { lines.lineEnd(it) },
                    depths = lines.depths,
                    spans = lines.spans,
                    received = text,
                )
            }

            JsonOutcome.NotContainer -> plain(text, null)

            JsonOutcome.TooDeep -> plain(text, TOO_DEEP_NOTE)

            is JsonOutcome.Invalid -> plain(text, if (text.endsWith(FieldCap.MARKER)) null else NOT_VALID_NOTE)
        }

        /** Cached, or small enough to build on the spot; null means [load] it. */
        fun ready(text: String): JsonDocument? {
            cache.get(text)?.let { return it }
            if (text.length > INSTANT_CHARS) return null
            return make(text).also { cache.put(text, it) }
        }

        /** Builds and caches; call it off the main thread. */
        fun load(text: String): JsonDocument = cache.get(text) ?: make(text).also { cache.put(text, it) }

        private val cache = DocumentCache(24)

        private fun plain(text: String, note: String?): JsonDocument {
            val starts = IntBuilder()
            val ends = IntBuilder()
            starts.add(0)
            var lineStart = 0
            var index = text.indexOf('\n')
            while (index >= 0) {
                val lineEnd = if (index > 0 && text[index - 1] == '\r') index - 1 else index
                ends.add(maxOf(lineEnd, lineStart))
                lineStart = index + 1
                starts.add(lineStart)
                index = text.indexOf('\n', lineStart)
            }
            ends.add(text.length)
            val lineStarts = starts.build()
            return JsonDocument(
                isJson = false,
                note = note,
                text = text,
                lineStarts = lineStarts,
                lineEnds = ends.build(),
                depths = IntArray(lineStarts.size),
                spans = JsonSpans.EMPTY,
                received = text,
            )
        }

        /** Where to end a row that starts at [start]: after a space or comma near the limit, else on a code point. */
        private fun cut(text: String, start: Int, end: Int): Int {
            val limit = minOf(start + MAX_ROW_CHARS, end)
            var at = limit
            while (at > limit - 64) {
                val c = text[at - 1]
                if (c == ' ' || c == ',') return at
                at--
            }
            at = limit
            if (at < end && at > start + 1 && Character.isLowSurrogate(text[at])) at--
            return at
        }
    }
}

/** A few recent documents, so switching tabs or screens never formats a body twice. */
private class DocumentCache(private val limit: Int) {
    private val map = object : LinkedHashMap<String, JsonDocument>(limit, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, JsonDocument>?) = size > limit
    }

    @Synchronized
    fun get(text: String): JsonDocument? = map[text]

    @Synchronized
    fun put(text: String, document: JsonDocument) {
        map[text] = document
    }
}
