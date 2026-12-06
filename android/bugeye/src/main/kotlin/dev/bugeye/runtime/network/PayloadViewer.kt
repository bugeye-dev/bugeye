package dev.bugeye.runtime.network

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import dev.bugeye.network.HttpExchange.BodyCapture
import dev.bugeye.runtime.core.counted
import dev.bugeye.runtime.persist.Base64Codec
import dev.bugeye.runtime.privacy.Redactor
import dev.bugeye.runtime.theme.CaptionText
import dev.bugeye.runtime.theme.LabelText
import dev.bugeye.runtime.theme.VGap

@Composable
internal fun PayloadViewer(
    body: BodyCapture,
    label: String,
    contentType: String? = null,
    copy: (String, String) -> Unit,
    shareBinary: ((label: String, bytes: ByteArray) -> Unit)? = null,
) {
    val raw = body.textOrNull()
    if (raw == null) {
        when (body) {
            is BodyCapture.Absent ->
                CaptionText(text = "No body", color = OnSurfaceMutedColor)

            is BodyCapture.TooLarge ->
                CaptionText(
                    text = "Not captured — ${counted(body.byteCount, "byte")} exceeds the 1 MB buffer limit. " +
                        "Large uploads are streamed straight through.",
                    color = WarningColor,
                )

            is BodyCapture.NotReadable ->
                CaptionText(text = "Not readable (${body.reason})", color = WarningColor)

            is BodyCapture.Pending ->
                CaptionText(text = "Still being received", color = OnSurfaceMutedColor)

            is BodyCapture.Binary -> {
                val encoded = body.reason?.let { " ($it)" }.orEmpty()
                CaptionText(text = "Binary, ${counted(body.byteCount, "byte")}$encoded", color = OnSurfaceMutedColor)
                val bytes = remember(body) { body.base64?.let(Base64Codec::decode) }
                if (bytes != null &&
                    shareBinary != null
                ) {
                    ActionButton("Share bytes (not masked)") { shareBinary(label, bytes) }
                }
            }

            else -> Unit
        }
        return
    }

    if (raw.isEmpty()) {
        CaptionText(text = "No body", color = OnSurfaceMutedColor)
        return
    }

    when (body) {
        is BodyCapture.Truncated ->
            CaptionText(
                text = "Showing the first ${counted(raw.length, "character")} of ${counted(body.byteCount, "byte")}.",
                color = WarningColor,
            )

        is BodyCapture.Incomplete ->
            CaptionText(
                text = "Closed before the end — ${counted(body.byteCount, "byte")} read.",
                color = WarningColor,
            )

        else -> Unit
    }

    val formatted = remember(raw) { formatJsonOrNull(raw) }
    var prettyPrint by rememberSaveable(raw) { mutableStateOf(formatted != null) }
    val shownText = if (prettyPrint && formatted != null) formatted else raw

    val pages = remember(shownText) { paginate(shownText) }
    var pageIndex by rememberSaveable(pages) { mutableIntStateOf(0) }

    var search by rememberSaveable(raw) { mutableStateOf("") }
    val matches = remember(shownText, search) { findOccurrences(shownText, search.trim()) }
    var matchIndex by rememberSaveable(matches) { mutableIntStateOf(0) }

    // Offsets index the whole body, so the page must follow the match.
    LaunchedEffect(matches, matchIndex) {
        matches.getOrNull(matchIndex)?.let { pageIndex = it / BODY_PAGE_SIZE }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        if (formatted != null) {
            ViewChoice("Formatted", selected = prettyPrint) { prettyPrint = true }
            ViewChoice("Raw", selected = !prettyPrint) { prettyPrint = false }
        }
        ActionButton("Copy") { copy(label, Redactor.maskBody(shownText, contentType)) }
    }

    BodySearchBar(
        query = search,
        onQueryChange = { search = it },
        matchCount = matches.size,
        matchIndex = matchIndex,
        onPrev = { matchIndex-- },
        onNext = { matchIndex++ },
    )

    val page = pages[pageIndex]
    val base = if (prettyPrint && formatted != null) {
        remember(page) { highlightJson(page) }
    } else {
        remember(page) { AnnotatedString(page) }
    }
    val body = remember(base, matches, matchIndex, pageIndex, search) {
        base.withMatchesHighlighted(
            matches = matches,
            activeIndex = matchIndex,
            needleLength = search.trim().length,
            pageStart = pageIndex * BODY_PAGE_SIZE,
        )
    }
    CaptionText(text = body, color = OnSurfaceColor)

    if (pages.size > 1) {
        VGap.H8()
        Row(verticalAlignment = Alignment.CenterVertically) {
            ActionButton("Prev", enabled = pageIndex > 0) { pageIndex-- }
            LabelText(
                text = "Page ${pageIndex + 1} of ${pages.size}",
                color = OnSurfaceMutedColor,
            )
            ActionButton("Next", enabled = pageIndex < pages.lastIndex) { pageIndex++ }
        }
    }
}

/** One of two side-by-side views: the one on show is accented, the other is muted. */
@Composable
private fun ViewChoice(text: String, selected: Boolean, onSelect: () -> Unit) {
    TextButton(onClick = onSelect, modifier = Modifier.semantics { this.selected = selected }) {
        CaptionText(text = text, color = if (selected) AccentColor else OnSurfaceMutedColor)
    }
}

@Composable
internal fun ActionButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled) {
        CaptionText(text = text, color = if (enabled) AccentColor else OnSurfaceMutedColor)
    }
}
