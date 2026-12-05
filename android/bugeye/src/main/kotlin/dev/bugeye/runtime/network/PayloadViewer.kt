package dev.bugeye.runtime.network

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.AnnotatedString
import dev.bugeye.network.HttpExchange.BodyCapture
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
                    text = "Not captured — ${body.byteCount} bytes exceeds the 1 MB buffer limit. " +
                        "Large uploads are streamed straight through.",
                    color = WarningColor,
                )

            is BodyCapture.NotReadable ->
                CaptionText(text = "Not readable (${body.reason})", color = WarningColor)

            is BodyCapture.Pending ->
                CaptionText(text = "Still being received", color = OnSurfaceMutedColor)

            is BodyCapture.Binary -> {
                val encoded = body.reason?.let { " ($it)" }.orEmpty()
                CaptionText(text = "Binary, ${body.byteCount} bytes$encoded", color = OnSurfaceMutedColor)
                // The raw bytes are kept only up to the capture limit; larger bodies have just a size.
                val bytes = remember(body) { body.base64?.let(Base64Codec::decode) }
                if (bytes != null && shareBinary != null) ActionButton("Share (bytes are not masked)") { shareBinary(label, bytes) }
            }

            else -> Unit
        }
        return
    }

    when (body) {
        is BodyCapture.Truncated ->
            CaptionText(
                text = "Showing the first ${raw.length} characters of ${body.byteCount} bytes.",
                color = WarningColor,
            )

        is BodyCapture.Incomplete ->
            CaptionText(
                text = "Closed before the end — ${body.byteCount} bytes were read.",
                color = WarningColor,
            )

        else -> Unit
    }

    val formatted = remember(raw) { formatJsonOrNull(raw) }
    var prettyPrint by remember(raw) { mutableStateOf(formatted != null) }
    val shownText = if (prettyPrint && formatted != null) formatted else raw

    val pages = remember(shownText) { paginate(shownText) }
    var pageIndex by remember(pages) { mutableIntStateOf(0) }

    var search by remember(raw) { mutableStateOf("") }
    val matches = remember(shownText, search) { findOccurrences(shownText, search.trim()) }
    var matchIndex by remember(matches) { mutableIntStateOf(0) }

    // Offsets are into the whole body, so stepping through matches has to carry the page with it.
    LaunchedEffect(matches, matchIndex) {
        matches.getOrNull(matchIndex)?.let { pageIndex = it / BODY_PAGE_SIZE }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        if (formatted != null) {
            ActionButton(if (prettyPrint) "Raw" else "Format JSON") { prettyPrint = !prettyPrint }
        }
        // Copy always yields the full body, never just the visible page, with secrets masked
        // whatever the capture state or format; unparseable text is masked best-effort.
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
        // Highlighting is done per visible page, so a large body costs no more than a small one.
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

@Composable
internal fun ActionButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled) {
        CaptionText(text = text, color = if (enabled) AccentColor else OnSurfaceMutedColor)
    }
}
