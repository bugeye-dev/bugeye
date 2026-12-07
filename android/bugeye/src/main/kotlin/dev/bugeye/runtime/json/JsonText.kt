package dev.bugeye.runtime.json

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import dev.bugeye.runtime.theme.BugeyeColors
import dev.bugeye.runtime.theme.BugeyeRadius
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.shimmer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The JSON colours for one theme, with their span styles made once. */
@Immutable
internal class JsonPalette(colors: BugeyeColors) {
    val punctuation: Color = colors.codePunctuation
    val plain: Color = colors.textPrimary
    val guide: Color = colors.borderStrong.copy(alpha = 0.5f)
    private val tokens = arrayOf(
        SpanStyle(color = colors.codeKey),
        SpanStyle(color = colors.codeString),
        SpanStyle(color = colors.codeNumber),
        SpanStyle(color = colors.codeLiteral),
    )
    val match: Color = colors.searchMatch
    val currentMatch: Color = colors.searchMatchActive

    fun style(token: JsonToken): SpanStyle = tokens[token.ordinal]

    companion object {
        private var cached: Pair<BugeyeColors, JsonPalette>? = null

        /** Built once per theme. */
        fun of(colors: BugeyeColors): JsonPalette =
            cached?.takeIf { it.first === colors }?.second ?: JsonPalette(colors).also { cached = colors to it }
    }
}

/** JetBrains Mono is 600 units wide on a 1000-unit em. */
internal const val CODE_ADVANCE_EM = 0.6f

/** Keeps about 24 characters of room for the text however deep the nesting goes. */
internal fun guideLevels(width: Dp, fontSizeDp: Float): Int {
    val advance = fontSizeDp * CODE_ADVANCE_EM
    return maxOf(1, ((width.value - advance * 24) / (advance * 2)).toInt())
}

internal fun JsonDocument.annotated(row: Int, palette: JsonPalette): AnnotatedString {
    val start = rowStart(row)
    val end = rowEnd(row)
    // A space keeps an empty row one line tall.
    if (start == end) return AnnotatedString(" ")
    val builder = AnnotatedString.Builder(end - start)
    builder.append(text, start, end)
    if (isJson) {
        var index = spans.firstEndingAfter(start)
        while (index < spans.size && spans.starts[index] < end) {
            builder.addStyle(
                palette.style(spans.token(index)),
                maxOf(spans.starts[index], start) - start,
                minOf(spans.ends[index], end) - start,
            )
            index++
        }
    }
    return builder.toAnnotatedString()
}

/** One row: its text after the indent, wrapping under itself, with a hairline for each level it sits in. */
@Composable
internal fun JsonRow(
    document: JsonDocument,
    row: Int,
    levels: Int,
    modifier: Modifier = Modifier,
    find: FindState? = null,
) {
    val palette = JsonPalette.of(BugeyeTheme.colors)
    val text = remember(document, row, palette) { document.annotated(row, palette) }
    // Matches are read and drawn at draw time, so a new search repaints rows without recomposing them.
    val layout = remember { arrayOfNulls<TextLayoutResult>(1) }
    val depth = minOf(document.rowDepth(row), levels)
    val style = rowStyle(depth, if (document.isJson) palette.punctuation else palette.plain)
    val guides = if (document.isJson && depth > 0) {
        val density = LocalDensity.current
        val advance = with(density) { BugeyeType.code.fontSize.toPx() } * CODE_ADVANCE_EM
        val hairline = 1f
        Modifier.drawBehind {
            for (level in 0 until depth) {
                val x = level * advance * 2 + (advance - hairline) / 2
                drawRect(palette.guide, topLeft = Offset(x, 0f), size = Size(hairline, size.height))
            }
        }
    } else {
        Modifier
    }
    val highlights = if (find == null) {
        Modifier
    } else {
        Modifier.drawBehind {
            val result = layout[0] ?: return@drawBehind
            val marks = JsonSearch.marks(document, row, find.matches, find.current)
            for (pair in 0 until marks.ranges.size / 2) {
                val start = marks.ranges[pair * 2]
                val end = minOf(marks.ranges[pair * 2 + 1], result.layoutInput.text.length)
                if (start >= end) continue
                val color = if (pair == marks.current) palette.currentMatch else palette.match
                drawPath(result.getPathForRange(start, end), color)
            }
        }
    }
    BasicText(
        text,
        modifier = modifier.fillMaxWidth().then(guides).then(highlights),
        style = style,
        onTextLayout = { layout[0] = it },
    )
}

private val rowStyles = HashMap<Long, TextStyle>()

/** Cached per depth and colour, so a row never allocates a style. */
private fun rowStyle(depth: Int, color: Color): TextStyle {
    val key = (depth.toLong() shl 32) xor color.value.toLong()
    return rowStyles.getOrPut(key) {
        val indent = (depth * 2 * CODE_ADVANCE_EM).em
        BugeyeType.code.copy(color = color, textIndent = TextIndent(firstLine = indent, restLine = indent))
    }
}

/** JSON, or any text, in the shared look: the quiet note, then the well with its rows. */
@Composable
internal fun JsonText(
    text: String,
    modifier: Modifier = Modifier,
    maxRows: Int = Int.MAX_VALUE,
    /** Off for inline values that sit straight on a card. */
    well: Boolean = true,
    selectable: Boolean = true,
) {
    var loaded by remember(text) { mutableStateOf(JsonDocument.ready(text)) }
    var slow by remember(text) { mutableStateOf(false) }
    if (loaded == null) {
        LaunchedEffect(text) {
            val timer = launch {
                delay(LOADER_DELAY_MS)
                slow = true
            }
            loaded = withContext(Dispatchers.Default) { JsonDocument.load(text) }
            timer.cancel()
        }
    }
    val document = loaded
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        document?.note?.let { JsonNote(it) }
        if (document == null) {
            JsonLoading(slow)
            return@Column
        }
        BoxWithConstraints(modifier = if (well) Modifier.jsonWell() else Modifier.fillMaxWidth()) {
            val levels = guideLevels(maxWidth, BugeyeType.code.fontSize.value)
            val rows = @Composable {
                Column {
                    for (row in 0 until minOf(document.rowCount, maxRows)) JsonRow(document, row, levels)
                }
            }
            if (selectable) SelectionContainer { rows() } else rows()
        }
    }
}

@Composable
internal fun JsonNote(text: String, modifier: Modifier = Modifier) {
    BugeyeText(text, BugeyeType.supporting, modifier = modifier, color = BugeyeTheme.colors.textSecondary)
}

/** The well before the text is ready: empty, then the shimmer once the wait passes 50 ms. */
@Composable
internal fun JsonLoading(slow: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(96.dp)
            .clip(RoundedCornerShape(BugeyeRadius.sm))
            .background(BugeyeTheme.colors.subtle)
            .shimmer(slow, label = "Loading"),
    )
}

@Composable
internal fun Modifier.jsonWell(): Modifier = fillMaxWidth()
    .clip(RoundedCornerShape(BugeyeRadius.sm))
    .background(BugeyeTheme.colors.subtle)
    .padding(12.dp)

internal const val LOADER_DELAY_MS = 50L
