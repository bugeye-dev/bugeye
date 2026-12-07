package dev.bugeye.runtime.network

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.bugeye.network.HttpExchange.BodyCapture
import dev.bugeye.runtime.core.counted
import dev.bugeye.runtime.json.CODE_ADVANCE_EM
import dev.bugeye.runtime.json.FindBar
import dev.bugeye.runtime.json.FindEffect
import dev.bugeye.runtime.json.FindState
import dev.bugeye.runtime.json.JsonDocument
import dev.bugeye.runtime.json.JsonLoading
import dev.bugeye.runtime.json.JsonNote
import dev.bugeye.runtime.json.JsonRow
import dev.bugeye.runtime.json.LOADER_DELAY_MS
import dev.bugeye.runtime.persist.Base64Codec
import dev.bugeye.runtime.privacy.Redactor
import dev.bugeye.runtime.theme.BugeyeButton
import dev.bugeye.runtime.theme.BugeyeRadius
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.ButtonSize
import dev.bugeye.runtime.theme.ButtonStyle
import dev.bugeye.runtime.theme.Card
import dev.bugeye.runtime.theme.Copier
import dev.bugeye.runtime.theme.CopyButton
import dev.bugeye.runtime.theme.SectionHeader
import dev.bugeye.runtime.theme.VGap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A captured body prepared for the call detail: its document, once ready, and Find in body. */
@Stable
internal class BodyView(val text: String) {
    var document by mutableStateOf(JsonDocument.ready(text))
    var slow by mutableStateOf(false)
    val find = FindState()

    /** The list index of the first row; set as the list is built. */
    var firstRowIndex = 0
}

/** Null when the body has no text to show. */
@Composable
internal fun rememberBodyView(body: BodyCapture): BodyView? {
    val text = body.textOrNull()?.takeIf { it.isNotEmpty() } ?: return null
    val view = remember(text) { BodyView(text) }
    if (view.document == null) {
        LaunchedEffect(view) {
            val timer = launch {
                delay(LOADER_DELAY_MS)
                view.slow = true
            }
            view.document = withContext(Dispatchers.Default) { JsonDocument.load(text) }
            timer.cancel()
        }
    }
    FindEffect(view.find, view.document)
    return view
}

/**
 * Brings the current match to about a third of the way down. One on screen glides there; a far one jumps to
 * just short of it and glides the rest, so the rows in between are never laid out.
 */
@Composable
internal fun FollowCurrentMatch(view: BodyView?, list: LazyListState, levels: Int, reduced: Boolean) {
    val instant by rememberUpdatedState(reduced)
    val density = LocalDensity.current
    val line = with(density) { BugeyeType.code.lineHeight.toPx() }
    val advance = with(density) { BugeyeType.code.fontSize.toPx() } * CODE_ADVANCE_EM
    val inset = with(density) { 56.dp.toPx() }
    LaunchedEffect(view, list, levels, line) {
        if (view == null) return@LaunchedEffect
        snapshotFlow { view.find.moves }.collectLatest {
            val document = view.document ?: return@collectLatest
            val matches = view.find.matches
            if (matches.count == 0) return@collectLatest
            val start = matches.start(view.find.current)
            val row = document.row(containing = start)
            val index = view.firstRowIndex + row
            val info = list.layoutInfo
            val viewport = info.viewportSize.height
            // A long row wraps, so aim at the match's line, estimated from how many characters fit on one.
            val indent = minOf(document.rowDepth(row), levels) * 2 * advance
            val perLine = maxOf(1, ((info.viewportSize.width - inset - indent) / advance).toInt())
            val top = ((start - document.rowStart(row)) / perLine * line).toInt() - viewport / 3
            val shown = info.visibleItemsInfo.firstOrNull { it.index == index }
            when {
                instant -> list.scrollToItem(index, top)

                shown != null -> list.animateScrollBy((shown.offset + top).toFloat())

                else -> {
                    val glide = if (index > list.firstVisibleItemIndex) viewport / 4 else -viewport / 4
                    list.scrollToItem(index, top - glide)
                    list.animateScrollBy(glide.toFloat())
                }
            }
        }
    }
}

/**
 * A body as list items: its title and Copy, any note, then Find in body pinned while its rows scroll by.
 * [firstIndex] is the list index of the first item added here.
 */
internal fun LazyListScope.payloadItems(
    key: String,
    body: BodyCapture,
    view: BodyView?,
    label: String,
    contentType: String?,
    copy: Copier,
    levels: Int,
    firstIndex: Int,
    shareBinary: ((label: String, bytes: ByteArray) -> Unit)? = null,
) {
    val document = view?.document
    item(key = "$key-title") {
        DisableSelection {
            Column(
                modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SectionHeader(
                    title = label,
                    trailing = view?.let {
                        {
                            CopyButton(copy.copied == label) {
                                val shown = it.document?.copyText ?: it.text
                                copy(label, Redactor.maskBody(shown, contentType))
                            }
                        }
                    },
                )
                if (view == null) {
                    Card { CaptureNote(body, label, shareBinary) }
                } else {
                    CaptureNote(body, label, shareBinary = null)
                    view.document?.note?.let { JsonNote(it) }
                }
            }
        }
    }
    if (view == null) return
    if (document == null) {
        item(key = "$key-loading") { JsonLoading(view.slow, Modifier.padding(horizontal = 16.dp)) }
        return
    }
    stickyHeader(key = "$key-find") {
        DisableSelection {
            val pinned = Modifier.background(BugeyeTheme.colors.canvas)
            FindBar(view.find, pinned.padding(start = 16.dp, top = 4.dp, end = 4.dp, bottom = 8.dp))
        }
    }
    item(key = "$key-top") { WellEdge(top = true) }
    view.firstRowIndex = firstIndex + 3
    items(document.rowCount, key = { "$key-$it" }, contentType = { "row" }) { row ->
        JsonRow(document, row, levels, Modifier.wellRow(), view.find)
    }
    item(key = "$key-bottom") { WellEdge(top = false) }
}

@Composable
private fun Modifier.wellRow(): Modifier =
    graphicsLayer().padding(horizontal = 16.dp).background(BugeyeTheme.colors.subtle).padding(horizontal = 12.dp)

/** The rounded top or bottom of the well that rows sit in. */
@Composable
private fun WellEdge(top: Boolean) {
    val radius = BugeyeRadius.sm
    val shape = if (top) {
        RoundedCornerShape(topStart = radius, topEnd = radius)
    } else {
        RoundedCornerShape(bottomStart = radius, bottomEnd = radius)
    }
    Box(
        modifier = Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .height(12.dp)
            .background(BugeyeTheme.colors.subtle, shape),
    )
}

/** What was captured, when it isn't the whole text: absent, too large, binary, cut short. */
@Composable
private fun CaptureNote(body: BodyCapture, label: String, shareBinary: ((String, ByteArray) -> Unit)?) {
    val raw = body.textOrNull()
    when (body) {
        is BodyCapture.Absent -> Note("No body")

        is BodyCapture.TooLarge -> Note(
            "Not captured: ${counted(body.byteCount, "byte")} exceeds the 1 MB buffer limit. " +
                "Large uploads are streamed straight through.",
            warn = true,
        )

        is BodyCapture.NotReadable -> Note("Not readable (${body.reason})", warn = true)

        is BodyCapture.Pending -> Note("Still being received")

        is BodyCapture.Binary -> {
            val kept = body.notKeptKind()
            if (kept != null) {
                Note("$kept, ${formatSize(body.byteCount)} (not kept)")
            } else {
                val encoded = body.reason?.let { " ($it)" }.orEmpty()
                Note("Binary, ${counted(body.byteCount, "byte")}$encoded")
            }
            val bytes = remember(body) { body.base64?.let(Base64Codec::decode) }
            if (bytes != null && shareBinary != null) {
                VGap.H8()
                ActionButton("Share bytes (not masked)") { shareBinary(label, bytes) }
            }
        }

        is BodyCapture.Truncated -> Note(
            "Showing the first ${counted(raw.orEmpty().length, "character")} of ${counted(body.byteCount, "byte")}.",
            warn = true,
        )

        is BodyCapture.Incomplete -> Note(
            "Closed before the end: ${counted(body.byteCount, "byte")} read.",
            warn = true,
        )

        else -> if (raw.isNullOrEmpty()) Note("No body")
    }
}

@Composable
private fun Note(text: String, warn: Boolean = false) {
    val colors = BugeyeTheme.colors
    BugeyeText(
        text,
        BugeyeType.supporting,
        color = if (warn) colors.warningText else colors.textSecondary,
        overflow = TextOverflow.Visible,
    )
}

@Composable
internal fun ActionButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    BugeyeButton(text, onClick, style = ButtonStyle.Ghost, size = ButtonSize.Small, enabled = enabled)
}

/** "Image", "Video" or "Audio" for a media body kept as a size only, else null. */
internal fun BodyCapture.Binary.notKeptKind(): String? {
    val media = reason?.removePrefix("not kept: ")?.takeIf { reason != it } ?: return null
    val kind = media.substringBefore('/')
    return kind.replaceFirstChar { it.uppercase() }.takeIf { it.isNotEmpty() }
}
