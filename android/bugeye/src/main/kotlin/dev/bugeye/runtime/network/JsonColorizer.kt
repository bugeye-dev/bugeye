package dev.bugeye.runtime.network

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import dev.bugeye.runtime.theme.BugeyeTheme

/**
 * Minimal JSON syntax highlighter.
 *
 * Hand-rolled rather than parsed: it runs over already pretty-printed text, must never throw on
 * malformed input, and only needs to colour tokens — so a single pass over the characters is both
 * simpler and more forgiving than re-parsing the document.
 */
internal fun highlightJson(json: String): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < json.length) {
        val c = json[i]
        when {
            c == '"' -> {
                val start = i
                i++
                var escaped = false
                while (i < json.length) {
                    val ch = json[i]
                    when {
                        escaped -> escaped = false
                        ch == '\\' -> escaped = true
                        ch == '"' -> break
                    }
                    i++
                }
                i = (i + 1).coerceAtMost(json.length)
                // A string followed by ':' is an object key, which gets its own colour.
                var lookahead = i
                while (lookahead < json.length && json[lookahead].isWhitespace()) lookahead++
                val isKey = lookahead < json.length && json[lookahead] == ':'
                withStyle(SpanStyle(color = if (isKey) JsonKeyColor else JsonStringColor)) {
                    append(json.substring(start, i))
                }
            }

            c.isDigit() || (c == '-' && i + 1 < json.length && json[i + 1].isDigit()) -> {
                val start = i
                i++
                while (i < json.length && (json[i].isDigit() || json[i] == '.' ||
                        json[i] == 'e' || json[i] == 'E' || json[i] == '+' || json[i] == '-')
                ) {
                    i++
                }
                withStyle(SpanStyle(color = JsonNumberColor)) { append(json.substring(start, i)) }
            }

            json.startsWith(TRUE, i) || json.startsWith(FALSE, i) || json.startsWith(NULL, i) -> {
                val token = when {
                    json.startsWith(TRUE, i) -> TRUE
                    json.startsWith(FALSE, i) -> FALSE
                    else -> NULL
                }
                withStyle(SpanStyle(color = JsonKeywordColor)) { append(token) }
                i += token.length
            }

            c == '{' || c == '}' || c == '[' || c == ']' || c == ':' || c == ',' -> {
                withStyle(SpanStyle(color = JsonPunctuationColor)) { append(c) }
                i++
            }

            else -> {
                append(c)
                i++
            }
        }
    }
}

private const val TRUE = "true"
private const val FALSE = "false"
private const val NULL = "null"

private val JsonKeyColor: Color get() = BugeyeTheme.jsonKey
private val JsonStringColor: Color get() = BugeyeTheme.jsonString
private val JsonNumberColor: Color get() = BugeyeTheme.jsonNumber
private val JsonKeywordColor: Color get() = BugeyeTheme.jsonKeyword
private val JsonPunctuationColor: Color get() = BugeyeTheme.textMuted