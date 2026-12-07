package dev.bugeye.runtime.json

import androidx.compose.runtime.Immutable

/** Where a query occurs in a document's text, in order. */
@Immutable
internal class JsonMatches(private val starts: IntArray, val length: Int, val capped: Boolean) {
    val count: Int get() = starts.size

    fun start(index: Int): Int = starts[index]

    /** The first match ending after [offset]. */
    fun firstEndingAfter(offset: Int): Int {
        var low = 0
        var high = count
        while (low < high) {
            val mid = (low + high) ushr 1
            if (starts[mid] + length <= offset) low = mid + 1 else high = mid
        }
        return low
    }

    companion object {
        val NONE = JsonMatches(IntArray(0), 0, capped = false)
    }
}

/** The matches inside one row, as start and end pairs relative to it, and which pair is the current one. */
@Immutable
internal class RowMarks(val ranges: IntArray, val current: Int) {
    val isEmpty: Boolean get() = ranges.isEmpty()

    override fun equals(other: Any?): Boolean =
        other is RowMarks && current == other.current && ranges.contentEquals(other.ranges)

    override fun hashCode(): Int = 31 * ranges.contentHashCode() + current

    companion object {
        val NONE = RowMarks(IntArray(0), -1)
    }
}

internal object JsonSearch {
    /** Past this the counter says "10,000+", so one character on a big body stays cheap. */
    const val MAX_MATCHES = 10_000

    fun fold(text: CharSequence): String {
        val chars = CharArray(text.length)
        for (i in chars.indices) chars[i] = foldChar(text[i])
        return String(chars)
    }

    /** Case-insensitive; a blank query finds nothing. */
    fun find(document: JsonDocument, query: String): JsonMatches = find(document.folded, query)

    fun find(folded: String, query: String): JsonMatches {
        if (query.isBlank()) return JsonMatches.NONE
        val needle = fold(query)
        val starts = IntBuilder()
        var from = folded.indexOf(needle)
        while (from >= 0 && starts.size < MAX_MATCHES) {
            starts.add(from)
            from = folded.indexOf(needle, from + needle.length)
        }
        return JsonMatches(starts.build(), needle.length, capped = from >= 0)
    }

    fun marks(document: JsonDocument, row: Int, matches: JsonMatches, current: Int): RowMarks {
        if (matches.count == 0) return RowMarks.NONE
        val start = document.rowStart(row)
        val end = document.rowEnd(row)
        var index = matches.firstEndingAfter(start)
        if (index >= matches.count || matches.start(index) >= end) return RowMarks.NONE
        val ranges = IntBuilder(4)
        var currentPair = -1
        while (index < matches.count && matches.start(index) < end) {
            val from = matches.start(index)
            if (index == current) currentPair = ranges.size / 2
            ranges.add(maxOf(from, start) - start)
            ranges.add(minOf(from + matches.length, end) - start)
            index++
        }
        return RowMarks(ranges.build(), currentPair)
    }

    private fun foldChar(c: Char): Char = Character.toLowerCase(Character.toUpperCase(c))
}
