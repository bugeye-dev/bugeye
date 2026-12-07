package dev.bugeye.runtime.json

/** What a coloured run of JSON is. Everything outside a run is punctuation. */
internal enum class JsonToken { KEY, STRING, NUMBER, LITERAL }

/** Why text is not valid JSON. Lines and columns count from 1; columns count code points. */
internal data class JsonError(val line: Int, val column: Int, val message: String) {
    val description: String get() = "Error at line $line, column $column: $message"
}

/** Coloured runs as offsets into a text, in order. */
internal class JsonSpans(val starts: IntArray, val ends: IntArray, private val kinds: ByteArray) {
    val size: Int get() = starts.size

    fun token(index: Int): JsonToken = JsonToken.entries[kinds[index].toInt()]

    /** The first run that ends after [offset]. */
    fun firstEndingAfter(offset: Int): Int {
        var low = 0
        var high = size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (ends[mid] <= offset) low = mid + 1 else high = mid
        }
        return low
    }

    companion object {
        val EMPTY = JsonSpans(IntArray(0), IntArray(0), ByteArray(0))
    }
}

internal class SpanBuilder(capacity: Int = 16) {
    private var starts = IntArray(capacity.coerceAtLeast(4))
    private var ends = IntArray(capacity.coerceAtLeast(4))
    private var kinds = ByteArray(capacity.coerceAtLeast(4))
    var size = 0
        private set

    fun add(start: Int, end: Int, token: JsonToken) {
        if (size == starts.size) {
            val grown = size * 2
            starts = starts.copyOf(grown)
            ends = ends.copyOf(grown)
            kinds = kinds.copyOf(grown)
        }
        starts[size] = start
        ends[size] = end
        kinds[size] = token.ordinal.toByte()
        size++
    }

    fun build(): JsonSpans = JsonSpans(starts.copyOf(size), ends.copyOf(size), kinds.copyOf(size))
}

internal class IntBuilder(capacity: Int = 16) {
    private var values = IntArray(capacity.coerceAtLeast(4))
    var size = 0
        private set

    fun add(value: Int) {
        if (size == values.size) values = values.copyOf(size * 2)
        values[size++] = value
    }

    fun build(): IntArray = values.copyOf(size)
}

/** Formatted JSON: line contents without their indent, joined by newlines, with a depth per line. */
internal class JsonLines(val text: String, val lineStarts: IntArray, val depths: IntArray, val spans: JsonSpans) {
    val lineCount: Int get() = lineStarts.size

    fun lineEnd(line: Int): Int = if (line + 1 < lineCount) lineStarts[line + 1] - 1 else text.length

    /** Every line with two spaces per level; lines after the first also start with [prefix]. */
    fun indentedText(prefix: String = ""): String {
        var indent = 0
        for (depth in depths) indent += depth * 2
        val out = StringBuilder(text.length + indent + prefix.length * lineCount)
        for (line in 0 until lineCount) {
            if (line > 0) out.append('\n').append(prefix)
            repeat(depths[line] * 2) { out.append(' ') }
            out.append(text, lineStarts[line], lineEnd(line))
        }
        return out.toString()
    }
}

internal sealed interface JsonOutcome {
    class Formatted(val lines: JsonLines) : JsonOutcome

    /** The text does not start with `{` or `[`. */
    data object NotContainer : JsonOutcome

    class Invalid(val error: JsonError) : JsonOutcome

    data object TooDeep : JsonOutcome
}

/** Strict RFC 8259 formatting in one pass: 2-space indent, keys in their order, tokens as received. */
internal object JsonFormatter {
    const val MAX_DEPTH = 512

    fun format(text: String): JsonOutcome = Pass(text).run()

    /** Null when valid; text that is not a container is not checked. */
    fun validate(text: String): JsonError? = (format(text) as? JsonOutcome.Invalid)?.error

    /** The formatted text with its indent, every line after the first starting with [indent]. */
    fun formattedText(text: String, indent: String = ""): String? =
        (format(text) as? JsonOutcome.Formatted)?.lines?.indentedText(indent)

    fun looksLikeJson(text: CharSequence): Boolean {
        val first = skipSpace(text, 0)
        return first < text.length && (text[first] == '{' || text[first] == '[')
    }

    fun isSpace(c: Char): Boolean = c == ' ' || c == '\n' || c == '\r' || c == '\t'

    fun skipSpace(text: CharSequence, from: Int): Int {
        var i = from
        while (i < text.length && isSpace(text[i])) i++
        return i
    }

    /** The line and column of [offset], counting code points. */
    fun position(text: CharSequence, offset: Int, message: String): JsonError {
        var line = 1
        var column = 1
        for (k in 0 until minOf(offset, text.length)) {
            val c = text[k]
            when {
                c == '\n' -> {
                    line++
                    column = 1
                }

                Character.isLowSurrogate(c) && k > 0 && Character.isHighSurrogate(text[k - 1]) -> Unit

                else -> column++
            }
        }
        return JsonError(line, column, message)
    }

    private class Pass(private val b: String) {
        private val n = b.length
        private val out = StringBuilder(n + n / 8 + 16)
        private val lineStarts = IntBuilder(n / 16 + 1).apply { add(0) }
        private val depths = IntBuilder(n / 16 + 1).apply { add(0) }
        private val spans = SpanBuilder(n / 8 + 1)
        private val stack = CharArray(MAX_DEPTH)
        private var depth = 0
        private var errorMessage = ""
        private var errorOffset = 0

        fun run(): JsonOutcome {
            var i = skipSpace(b, 0)
            if (i >= n || (b[i] != '{' && b[i] != '[')) return JsonOutcome.NotContainer
            var state = VALUE
            while (true) {
                i = skipSpace(b, i)
                if (i >= n) return fail("unexpected end", n)
                val c = b[i]
                when (state) {
                    VALUE -> when (c) {
                        '{', '[' -> {
                            if (depth >= MAX_DEPTH) return JsonOutcome.TooDeep
                            val closer = if (c == '{') '}' else ']'
                            out.append(c)
                            val j = skipSpace(b, i + 1)
                            if (j < n && b[j] == closer) {
                                out.append(closer)
                                i = j + 1
                                state = AFTER_VALUE
                            } else {
                                stack[depth++] = c
                                newLine()
                                i++
                                state = if (c == '{') KEY else VALUE
                            }
                        }

                        '"' -> {
                            val end = stringEnd(i)
                            if (end < 0) return fail(errorMessage, errorOffset)
                            copy(i, end, JsonToken.STRING)
                            i = end
                            state = AFTER_VALUE
                        }

                        '-', in '0'..'9' -> {
                            val end = numberEnd(i)
                            if (end < 0) return fail("invalid number", i)
                            copy(i, end, JsonToken.NUMBER)
                            i = end
                            state = AFTER_VALUE
                        }

                        't', 'f', 'n' -> {
                            val word = if (c == 't') {
                                "true"
                            } else if (c == 'f') {
                                "false"
                            } else {
                                "null"
                            }
                            if (!b.startsWith(word, i)) return fail("expected a value", i)
                            copy(i, i + word.length, JsonToken.LITERAL)
                            i += word.length
                            state = AFTER_VALUE
                        }

                        else -> return fail("expected a value", i)
                    }

                    KEY -> {
                        if (c != '"') return fail("expected a key", i)
                        val end = stringEnd(i)
                        if (end < 0) return fail(errorMessage, errorOffset)
                        copy(i, end, JsonToken.KEY)
                        i = end
                        state = COLON
                    }

                    COLON -> {
                        if (c != ':') return fail("expected ':'", i)
                        out.append(": ")
                        i++
                        state = VALUE
                    }

                    else -> {
                        val top = stack[depth - 1]
                        if (c == ',') {
                            out.append(',')
                            newLine()
                            i++
                            state = if (top == '{') KEY else VALUE
                        } else if (c == (if (top == '{') '}' else ']')) {
                            depth--
                            newLine()
                            out.append(c)
                            i++
                        } else {
                            return fail("expected ','", i)
                        }
                    }
                }
                if (state == AFTER_VALUE && depth == 0) {
                    i = skipSpace(b, i)
                    return if (i == n) {
                        JsonOutcome.Formatted(
                            JsonLines(out.toString(), lineStarts.build(), depths.build(), spans.build()),
                        )
                    } else {
                        fail("unexpected text after the JSON", i)
                    }
                }
            }
        }

        private fun fail(message: String, offset: Int) = JsonOutcome.Invalid(position(b, offset, message))

        private fun newLine() {
            out.append('\n')
            lineStarts.add(out.length)
            depths.add(depth)
        }

        private fun copy(start: Int, end: Int, token: JsonToken) {
            val from = out.length
            out.append(b, start, end)
            spans.add(from, out.length, token)
        }

        /** The offset just past the closing quote, or -1 with the error set. */
        private fun stringEnd(opening: Int): Int {
            var i = opening + 1
            while (i < n) {
                val c = b[i]
                when {
                    c == '"' -> return i + 1

                    c == '\\' -> {
                        if (i + 1 >= n) break
                        when (b[i + 1]) {
                            '"', '\\', '/', 'b', 'f', 'n', 'r', 't' -> i += 2

                            'u' -> {
                                if (i + 5 >= n || !(2..5).all { isHex(b[i + it]) }) return error("invalid escape", i)
                                i += 6
                            }

                            else -> return error("invalid escape", i)
                        }
                    }

                    // A raw line break almost always means the closing quote is missing.
                    c == '\n' || c == '\r' -> return error("unterminated string", opening)

                    c < ' ' -> return error("control character in string", i)

                    else -> i++
                }
            }
            return error("unterminated string", opening)
        }

        private fun error(message: String, offset: Int): Int {
            errorMessage = message
            errorOffset = offset
            return -1
        }

        /** `-? (0 | [1-9][0-9]*) (. [0-9]+)? ([eE] [+-]? [0-9]+)?`, or -1. */
        private fun numberEnd(start: Int): Int {
            var i = start
            fun digits(): Boolean {
                val first = i
                while (i < n && b[i] in '0'..'9') i++
                return i > first
            }
            if (b[i] == '-') i++
            if (i >= n) return -1
            if (b[i] == '0') {
                i++
            } else if (!digits()) {
                return -1
            }
            if (i < n && b[i] == '.') {
                i++
                if (!digits()) return -1
            }
            if (i < n && (b[i] == 'e' || b[i] == 'E')) {
                i++
                if (i < n && (b[i] == '+' || b[i] == '-')) i++
                if (!digits()) return -1
            }
            return i
        }

        private fun isHex(c: Char) = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'
    }

    private const val VALUE = 0
    private const val KEY = 1
    private const val COLON = 2
    private const val AFTER_VALUE = 3
}
