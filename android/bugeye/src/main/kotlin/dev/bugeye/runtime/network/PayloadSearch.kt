package dev.bugeye.runtime.network

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import dev.bugeye.runtime.theme.BugeyeButton
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.ButtonSize
import dev.bugeye.runtime.theme.ButtonStyle
import dev.bugeye.runtime.theme.Icon
import dev.bugeye.runtime.theme.SearchField
import dev.bugeye.runtime.theme.Symbol
import dev.bugeye.runtime.theme.tnum

@Composable
internal fun BodySearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    matchCount: Int,
    matchIndex: Int,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    placeholder: String = "Find in body",
) {
    val colors = BugeyeTheme.colors
    SearchField(
        value = query,
        onValueChange = onQueryChange,
        placeholder = placeholder,
        modifier = Modifier.padding(vertical = 4.dp),
        trailing = {
            if (query.isNotEmpty()) {
                Box(
                    modifier = Modifier.size(40.dp).clickable(role = Role.Button) { onQueryChange("") }
                        .semantics { contentDescription = "Clear search" },
                    contentAlignment = Alignment.Center,
                ) { Icon(Symbol.Close, colors.textSecondary, size = 16.dp) }
            }
        },
    )

    if (query.isBlank()) return

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BugeyeText(
            text = when {
                matchCount == 0 -> "No matches"
                matchCount >= MAX_BODY_MATCHES -> "${matchIndex + 1} of $MAX_BODY_MATCHES+"
                else -> "${matchIndex + 1} of $matchCount"
            },
            style = BugeyeType.supportingStrong.tnum,
            color = if (matchCount == 0) colors.warningText else colors.textSecondary,
            modifier = Modifier.weight(1f),
        )
        BugeyeButton("Prev", onPrev, style = ButtonStyle.Ghost, size = ButtonSize.Small, enabled = matchIndex > 0)
        BugeyeButton(
            "Next",
            onNext,
            style = ButtonStyle.Ghost,
            size = ButtonSize.Small,
            enabled =
                matchIndex < matchCount - 1,
        )
    }
}

/** An [activeIndex] of -1 marks no hit, since the mock editor's caret selection shows it. */
internal fun AnnotatedString.withMatchesHighlighted(
    matches: List<Int>,
    activeIndex: Int,
    needleLength: Int,
    pageStart: Int = 0,
): AnnotatedString {
    if (matches.isEmpty() || needleLength == 0) return this
    val pageEnd = pageStart + length
    return buildAnnotatedString {
        append(this@withMatchesHighlighted)
        matches.forEachIndexed { index, offset ->
            if (offset >= pageEnd || offset + needleLength <= pageStart) return@forEachIndexed
            val start = (offset - pageStart).coerceAtLeast(0)
            val end = (offset + needleLength - pageStart).coerceAtMost(length)
            val style = if (index == activeIndex) {
                SpanStyle(background = ActiveMatchColor, color = MatchTextColor)
            } else {
                SpanStyle(background = MatchColor)
            }
            addStyle(style, start, end)
        }
    }
}

internal val MatchColor: Color get() = BugeyeTheme.colors.searchMatch
internal val ActiveMatchColor: Color get() = BugeyeTheme.colors.searchMatchActive
internal val MatchTextColor: Color get() = BugeyeTheme.colors.textPrimary
