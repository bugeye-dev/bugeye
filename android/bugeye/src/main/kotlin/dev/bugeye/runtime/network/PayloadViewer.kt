package dev.bugeye.runtime.network

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.bugeye.network.HttpExchange.BodyCapture
import dev.bugeye.runtime.core.counted
import dev.bugeye.runtime.persist.Base64Codec
import dev.bugeye.runtime.privacy.Redactor
import dev.bugeye.runtime.theme.BugeyeButton
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.ButtonSize
import dev.bugeye.runtime.theme.ButtonStyle
import dev.bugeye.runtime.theme.CodeBlock
import dev.bugeye.runtime.theme.Copier
import dev.bugeye.runtime.theme.Tabs
import dev.bugeye.runtime.theme.VGap
import dev.bugeye.runtime.theme.tnum

@Composable
internal fun PayloadViewer(
    body: BodyCapture,
    label: String,
    contentType: String? = null,
    copy: Copier,
    shareBinary: ((label: String, bytes: ByteArray) -> Unit)? = null,
) {
    val colors = BugeyeTheme.colors
    val raw = body.textOrNull()
    if (raw == null) {
        when (body) {
            is BodyCapture.Absent -> Note("No body")

            is BodyCapture.TooLarge ->
                Note(
                    "Not captured: ${counted(body.byteCount, "byte")} exceeds the 1 MB buffer limit. " +
                        "Large uploads are streamed straight through.",
                    warn = true,
                )

            is BodyCapture.NotReadable -> Note("Not readable (${body.reason})", warn = true)

            is BodyCapture.Pending -> Note("Still being received")

            is BodyCapture.Binary -> {
                val encoded = body.reason?.let { " ($it)" }.orEmpty()
                Note("Binary, ${counted(body.byteCount, "byte")}$encoded")
                val bytes = remember(body) { body.base64?.let(Base64Codec::decode) }
                if (bytes != null && shareBinary != null) {
                    VGap.H8()
                    ActionButton("Share bytes (not masked)") { shareBinary(label, bytes) }
                }
            }

            else -> Unit
        }
        return
    }

    if (raw.isEmpty()) {
        Note("No body")
        return
    }

    when (body) {
        is BodyCapture.Truncated ->
            Note(
                "Showing the first ${counted(raw.length, "character")} of ${counted(body.byteCount, "byte")}.",
                warn = true,
            )

        is BodyCapture.Incomplete ->
            Note("Closed before the end: ${counted(body.byteCount, "byte")} read.", warn = true)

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

    if (formatted != null) {
        Tabs(
            labels = listOf("Formatted", "Raw"),
            selected = if (prettyPrint) 0 else 1,
            onSelect = { prettyPrint = it == 0 },
            fillWidth = false,
        )
        VGap.H12()
    }

    BodySearchBar(
        query = search,
        onQueryChange = { search = it },
        matchCount = matches.size,
        matchIndex = matchIndex,
        onPrev = { matchIndex-- },
        onNext = { matchIndex++ },
    )
    VGap.H8()

    val page = pages[pageIndex]
    val base = if (prettyPrint && formatted != null) {
        remember(page) { highlightJson(page) }
    } else {
        remember(page) { AnnotatedString(page) }
    }
    val text = remember(base, matches, matchIndex, pageIndex, search) {
        base.withMatchesHighlighted(
            matches = matches,
            activeIndex = matchIndex,
            needleLength = search.trim().length,
            pageStart = pageIndex * BODY_PAGE_SIZE,
        )
    }
    CodeBlock(
        text = text,
        title = label,
        onCopy = { copy(label, Redactor.maskBody(shownText, contentType)) },
        copied = copy.copied == label,
    )

    if (pages.size > 1) {
        VGap.H12()
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionButton("Prev", enabled = pageIndex > 0) { pageIndex-- }
            BugeyeText(
                "Page ${pageIndex + 1} of ${pages.size}",
                BugeyeType.supportingStrong.tnum,
                color = colors.textSecondary,
                modifier = Modifier.weight(1f),
            )
            ActionButton("Next", enabled = pageIndex < pages.lastIndex) { pageIndex++ }
        }
    }
}

@Composable
private fun Note(text: String, warn: Boolean = false) {
    val colors = BugeyeTheme.colors
    BugeyeText(
        text,
        BugeyeType.supporting,
        color = if (warn) colors.warningText else colors.textSecondary,
        overflow = androidx.compose.ui.text.style.TextOverflow.Visible,
    )
}

@Composable
internal fun ActionButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    BugeyeButton(text, onClick, style = ButtonStyle.Ghost, size = ButtonSize.Small, enabled = enabled)
}
