package dev.bugeye.runtime.json

/** Colours text without parsing it, for text that is already laid out or still being typed. */
internal object JsonTokenizer {

    /** Adds runs for `text[from, to)`, shifted by [offset]. A string never runs past [to]. */
    fun scan(text: CharSequence, from: Int, to: Int, offset: Int, into: SpanBuilder) {
        var i = from
        while (i < to) {
            val c = text[i]
            if (c == '"') {
                var j = i + 1
                while (j < to && text[j] != '"' && text[j] != '\n') j += if (text[j] == '\\') 2 else 1
                val stop = if (j < to && text[j] == '"') j + 1 else minOf(j, to)
                var next = stop
                while (next < to && (text[next] == ' ' || text[next] == '\t')) next++
                val token = if (next < to && text[next] == ':') JsonToken.KEY else JsonToken.STRING
                into.add(i + offset, stop + offset, token)
                i = stop
                continue
            }
            val startsWord = i == from || !isWordChar(text[i - 1])
            if (startsWord && (c.isAsciiDigit() || (c == '-' && i + 1 < to && text[i + 1].isAsciiDigit()))) {
                var j = i + 1
                while (j < to && isNumberChar(text[j])) j++
                if (j < to && (isWordChar(text[j]) || text[j] == ':')) {
                    // A date or an identifier, not a number: leave the whole word plain.
                    while (j < to && !isBreak(text[j])) j++
                } else {
                    into.add(i + offset, j + offset, JsonToken.NUMBER)
                }
                i = j
                continue
            }
            if (startsWord) {
                val length = literalLength(text, i, to)
                if (length > 0) {
                    into.add(i + offset, i + length + offset, JsonToken.LITERAL)
                    i += length
                    continue
                }
            }
            i++
        }
    }

    fun scan(text: CharSequence): JsonSpans = SpanBuilder(text.length / 8 + 1).also {
        scan(text, 0, text.length, 0, it)
    }.build()

    private fun literalLength(text: CharSequence, at: Int, end: Int): Int {
        for (word in LITERALS) {
            if (at + word.length > end) continue
            var same = true
            for (k in word.indices) {
                if (text[at + k] != word[k]) {
                    same = false
                    break
                }
            }
            if (same && (at + word.length == end || !isWordChar(text[at + word.length]))) return word.length
        }
        return 0
    }

    private val LITERALS = arrayOf("true", "false", "null")

    private fun Char.isAsciiDigit() = this in '0'..'9'

    private fun isNumberChar(c: Char) = c.isAsciiDigit() || c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-'

    private fun isWordChar(c: Char) = c.isAsciiDigit() || c in 'a'..'z' || c in 'A'..'Z' || c == '_' || c.code >= 0x80

    private fun isBreak(c: Char) =
        c == ' ' || c == ',' || c == '"' || c == '\t' || c == '\n' || c == '{' || c == '}' || c == '[' || c == ']'
}
