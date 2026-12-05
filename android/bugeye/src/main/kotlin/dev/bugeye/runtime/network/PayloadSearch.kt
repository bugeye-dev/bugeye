package dev.bugeye.runtime.network

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import dev.bugeye.runtime.theme.CaptionText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.LabelText
import dev.bugeye.runtime.theme.SearchBarShape

/**
 * Find-in-body search bar: query field plus the match counter and step controls.
 *
 * Shared by the captured-call viewer and the mock editor, which navigate hits very differently —
 * one pages static text, the other moves the caret in an editable field — but present them the same.
 */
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
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        shape = SearchBarShape,
        placeholder = { CaptionText(text = placeholder, color = SearchOnSurfaceMuted) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                CaptionText(
                    text = "Clear",
                    color = SearchAccent,
                    modifier = Modifier
                        .clickable { onQueryChange("") }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        },
        // Pinned explicitly: Material3's defaults resolve to near-black text on this surface.
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = SearchOnSurface,
            unfocusedTextColor = SearchOnSurface,
            cursorColor = BugeyeTheme.accent,
            focusedBorderColor = BugeyeTheme.accent,
            unfocusedBorderColor = BugeyeTheme.accent,
        ),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    )

    if (query.isBlank()) return

    Row(verticalAlignment = Alignment.CenterVertically) {
        LabelText(
            text = when {
                matchCount == 0 -> "No matches"
                matchCount >= MAX_BODY_MATCHES -> "${matchIndex + 1} of $MAX_BODY_MATCHES+"
                else -> "${matchIndex + 1} of $matchCount"
            },
            color = if (matchCount == 0) SearchWarning else SearchOnSurfaceMuted,
        )
        StepButton("Prev", enabled = matchIndex > 0, onClick = onPrev)
        StepButton("Next", enabled = matchIndex < matchCount - 1, onClick = onNext)
    }
}

@Composable
private fun StepButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled) {
        CaptionText(text = text, color = if (enabled) SearchAccent else SearchOnSurfaceMuted)
    }
}

/**
 * Overlays search hits on body text.
 *
 * Only the hits falling inside the rendered window are painted — [pageStart] is the offset of that
 * window within the full body, so callers that render everything at once pass 0. An [activeIndex]
 * of -1 means no hit is singled out, which is what the mock editor wants: there the caret selection
 * already marks the current one.
 */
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
            // A hit straddling a window boundary is clipped to the part actually rendered here.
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

internal val MatchColor: Color get() = BugeyeTheme.highlight
internal val ActiveMatchColor: Color get() = BugeyeTheme.highlightActive
internal val MatchTextColor: Color get() = BugeyeTheme.onHighlight
private val SearchOnSurface: Color get() = BugeyeTheme.textPrimary
private val SearchOnSurfaceMuted: Color get() = BugeyeTheme.textSecondary
private val SearchAccent: Color get() = BugeyeTheme.accent
private val SearchWarning: Color get() = BugeyeTheme.warning