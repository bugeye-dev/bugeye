package dev.bugeye.runtime.privacy

/**
 * A strict RFC 8259 reader, small and without recursion. Masking must never rely on a platform
 * parser: Android's `org.json` accepts single quotes, unquoted keys, comments, trailing commas and
 * text after the value, and a body that only passes there must be masked by the text scanner
 * instead.
 */
internal object StrictJson {

    /** Nesting deeper than this is not accepted. */
    const val MAX_DEPTH = 256

    private enum class Expect { VALUE, FIRST_KEY, KEY, COLON, FIRST_ELEMENT, AFTER_VALUE }

    /** True when all of [text] is one JSON object or array, with only JSON whitespace around it. */
    fun isContainer(text: String): Boolean {
        val length = text.length
        var index = skipWhitespace(text, 0)
        if (index >= length || (text[index] != '{' && text[index] != '[')) return false
        val isObject = BooleanArray(MAX_DEPTH)
        var depth = 0
        var expect = Expect.VALUE
        while (true) {
            index = skipWhitespace(text, index)
            if (expect == Expect.AFTER_VALUE && depth == 0) return index == length
            if (index >= length) return false
            val c = text[index]
            when (expect) {
                Expect.VALUE -> {
                    when {
                        c == '{' || c == '[' -> {
                            if (depth == MAX_DEPTH) return false
                            isObject[depth++] = c == '{'
                            index++
                            expect = if (c == '{') Expect.FIRST_KEY else Expect.FIRST_ELEMENT
                        }
                        else -> {
                            index = scalarEnd(text, index)
                            if (index < 0) return false
                            expect = Expect.AFTER_VALUE
                        }
                    }
                }
                Expect.FIRST_KEY -> {
                    if (c == '}') {
                        depth--
                        index++
                        expect = Expect.AFTER_VALUE
                    } else {
                        index = stringEnd(text, index)
                        if (index < 0) return false
                        expect = Expect.COLON
                    }
                }
                Expect.KEY -> {
                    index = stringEnd(text, index)
                    if (index < 0) return false
                    expect = Expect.COLON
                }
                Expect.COLON -> {
                    if (c != ':') return false
                    index++
                    expect = Expect.VALUE
                }
                Expect.FIRST_ELEMENT -> {
                    if (c == ']') {
                        depth--
                        index++
                        expect = Expect.AFTER_VALUE
                    } else {
                        expect = Expect.VALUE
                    }
                }
                Expect.AFTER_VALUE -> {
                    val inObject = isObject[depth - 1]
                    when {
                        c == ',' -> {
                            index++
                            expect = if (inObject) Expect.KEY else Expect.VALUE
                        }
                        c == '}' && inObject || c == ']' && !inObject -> {
                            depth--
                            index++
                        }
                        else -> return false
                    }
                }
            }
        }
    }

    /** The text of a JSON string's contents with its escapes resolved; [raw] itself when an escape is malformed. */
    fun unescape(raw: String): String {
        if ('\\' !in raw) return raw
        val out = StringBuilder(raw.length)
        var index = 0
        while (index < raw.length) {
            val c = raw[index++]
            if (c != '\\') {
                out.append(c)
                continue
            }
            if (index >= raw.length) return raw
            when (val escape = raw[index++]) {
                '"', '\\', '/' -> out.append(escape)
                'b' -> out.append('\b')
                'f' -> out.append('\u000C')
                'n' -> out.append('\n')
                'r' -> out.append('\r')
                't' -> out.append('\t')
                'u' -> {
                    if (index + 4 > raw.length) return raw
                    val code = raw.substring(index, index + 4).toIntOrNull(16) ?: return raw
                    if (raw[index] == '+' || raw[index] == '-') return raw
                    out.append(code.toChar())
                    index += 4
                }
                else -> return raw
            }
        }
        return out.toString()
    }

    private fun skipWhitespace(text: String, from: Int): Int {
        var index = from
        while (index < text.length) {
            val c = text[index]
            if (c != ' ' && c != '\t' && c != '\n' && c != '\r') break
            index++
        }
        return index
    }

    /** One past the string that starts at [start] (a quote); -1 when it is not a valid JSON string. */
    private fun stringEnd(text: String, start: Int): Int {
        if (text[start] != '"') return -1
        var index = start + 1
        while (index < text.length) {
            val c = text[index]
            when {
                c == '"' -> return index + 1
                c < ' ' -> return -1
                c == '\\' -> {
                    if (index + 1 >= text.length) return -1
                    when (text[index + 1]) {
                        '"', '\\', '/', 'b', 'f', 'n', 'r', 't' -> index += 2
                        'u' -> {
                            if (index + 6 > text.length) return -1
                            for (offset in 2..5) if (!isHex(text[index + offset])) return -1
                            index += 6
                        }
                        else -> return -1
                    }
                }
                else -> index++
            }
        }
        return -1
    }

    private fun isHex(c: Char) = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

    /** One past the string, number, `true`, `false` or `null` at [start]; -1 when there is none. */
    private fun scalarEnd(text: String, start: Int): Int {
        val c = text[start]
        return when {
            c == '"' -> stringEnd(text, start)
            c == 't' -> literalEnd(text, start, "true")
            c == 'f' -> literalEnd(text, start, "false")
            c == 'n' -> literalEnd(text, start, "null")
            c == '-' || c in '0'..'9' -> numberEnd(text, start)
            else -> -1
        }
    }

    private fun literalEnd(text: String, start: Int, word: String): Int =
        if (text.startsWith(word, start)) start + word.length else -1

    /** `-? (0 | [1-9][0-9]*) (. [0-9]+)? ([eE] [+-]? [0-9]+)?` */
    private fun numberEnd(text: String, start: Int): Int {
        var index = start
        if (text[index] == '-') index++
        if (index >= text.length) return -1
        if (text[index] == '0') {
            index++
        } else if (text[index] in '1'..'9') {
            while (index < text.length && text[index] in '0'..'9') index++
        } else {
            return -1
        }
        if (index < text.length && text[index] == '.') {
            index++
            val digits = index
            while (index < text.length && text[index] in '0'..'9') index++
            if (index == digits) return -1
        }
        if (index < text.length && (text[index] == 'e' || text[index] == 'E')) {
            index++
            if (index < text.length && (text[index] == '+' || text[index] == '-')) index++
            val digits = index
            while (index < text.length && text[index] in '0'..'9') index++
            if (index == digits) return -1
        }
        return index
    }
}
