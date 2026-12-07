package dev.bugeye.runtime.mocking

import android.text.SpannableStringBuilder
import android.text.TextUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.res.ResourcesCompat
import dev.bugeye.runtime.R
import dev.bugeye.runtime.json.FIND_DEBOUNCE_MS
import dev.bugeye.runtime.json.FindBar
import dev.bugeye.runtime.json.FindState
import dev.bugeye.runtime.json.JsonDocument
import dev.bugeye.runtime.json.JsonFormatter
import dev.bugeye.runtime.json.JsonLoading
import dev.bugeye.runtime.json.JsonMatches
import dev.bugeye.runtime.json.JsonSearch
import dev.bugeye.runtime.json.JsonToken
import dev.bugeye.runtime.json.LOADER_DELAY_MS
import dev.bugeye.runtime.json.SYNC_FIND_CHARS
import dev.bugeye.runtime.theme.BugeyeButton
import dev.bugeye.runtime.theme.BugeyeColors
import dev.bugeye.runtime.theme.BugeyeRadius
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.ButtonSize
import dev.bugeye.runtime.theme.VGap
import dev.bugeye.runtime.theme.rememberReducedMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** "Valid JSON", "Not JSON" or where the JSON breaks; nothing for an empty body. */
internal fun bodyStatus(text: String): String? = when {
    text.isBlank() -> null
    !JsonFormatter.looksLikeJson(text) -> "Not JSON"
    else -> JsonFormatter.validate(text)?.description ?: "Valid JSON"
}

/** The body as the editor opens it: formatted when it is valid JSON, and already coloured. */
private class OpenedBody(val text: String, val styled: SpannableStringBuilder, val status: String?)

private fun open(body: String, ink: EditorInk): OpenedBody {
    val text = JsonFormatter.formattedText(body) ?: body
    return OpenedBody(text, styledBody(text, ink), bodyStatus(text))
}

/** The full-screen editor for a mock's response body, with Find and a quiet status line under it. */
@Composable
internal fun BodyEditorScreen(body: String, onBodyChange: (String) -> Unit, onDone: () -> Unit) {
    val colors = BugeyeTheme.colors
    val context = LocalContext.current
    val density = LocalDensity.current
    val windowWidth = LocalWindowInfo.current.containerSize.width
    val ink = remember(density, windowWidth) {
        val code = BugeyeType.code
        EditorInk(
            ResourcesCompat.getFont(context, R.font.bugeye_jetbrains_mono),
            with(density) { code.fontSize.toPx() },
            with(density) { code.lineHeight.toPx() },
        ).apply {
            // The editor spans the screen less its margins; the view corrects this once it is measured.
            lineChars = ((windowWidth - with(density) { EDITOR_INSET.toPx() }) / advance).toInt()
        }
    }

    val latestBodyChange by rememberUpdatedState(onBodyChange)
    var opened by remember { mutableStateOf(if (body.length < JsonDocument.INSTANT_CHARS) open(body, ink) else null) }
    var slow by remember { mutableStateOf(false) }
    var editor by remember { mutableStateOf<BodyEditText?>(null) }
    var edits by remember { mutableIntStateOf(0) }
    // The text Find and the status last ran on; it trails the editor until typing pauses.
    var checked by remember { mutableStateOf(opened?.text ?: body) }
    var status by remember { mutableStateOf(opened?.status) }
    val find = remember { FindState() }

    LaunchedEffect(Unit) {
        val ready = opened ?: run {
            val flag = launch {
                delay(LOADER_DELAY_MS)
                slow = true
            }
            withContext(Dispatchers.Default) { open(body, ink) }.also { flag.cancel() }
        }
        opened = ready
        checked = ready.text
        status = ready.status
        if (ready.text != body) latestBodyChange(ready.text)
    }
    LaunchedEffect(editor) {
        val view = editor ?: return@LaunchedEffect
        val copy = TextCopy()
        snapshotFlow { edits }.drop(1).collectLatest {
            val text = copy.of(view.text)
            latestBodyChange(text)
            checked = text
            status = withContext(Dispatchers.Default) { bodyStatus(text) }
        }
    }
    DisposableEffect(editor) {
        val view = editor
        // Half a body is never handed back: until it is all in, the draft keeps the opened text.
        onDispose { view?.takeIf { it.loaded }?.let { latestBodyChange(it.text.toString()) } }
    }
    EditorFindEffect(find) { checked }
    val reduced by rememberUpdatedState(rememberReducedMotion())
    LaunchedEffect(find, editor) {
        val view = editor ?: return@LaunchedEffect
        snapshotFlow { find.moves }.drop(1).collect {
            val matches = find.matches
            if (matches.count > 0) view.reveal(matches.start(find.current), animate = !reduced)
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BugeyeText("Response body", BugeyeType.titleLarge, modifier = Modifier.weight(1f))
            BugeyeButton("Done", onDone, size = ButtonSize.Small)
        }
        VGap.H8()
        FindBar(find, placeholder = "Find in response body")
        VGap.H8()
        Box(
            modifier = Modifier.weight(1f).fillMaxWidth()
                .clip(RoundedCornerShape(BugeyeRadius.sm)).background(colors.subtle),
        ) {
            val ready = opened
            if (ready == null) {
                JsonLoading(slow)
            } else {
                AndroidView(
                    factory = {
                        BodyEditText(it, ink).apply {
                            load(ready.styled)
                            onPaused = { edits++ }
                            editor = this
                        }
                    },
                    update = {
                        ink.paint(colors)
                        it.applyInk()
                        it.mark(find.matches, find.current)
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        StatusLine { status }
    }
}

/** Reads [status] in its own scope, so a new status redraws only this line. */
@Composable
private fun StatusLine(status: () -> String?) {
    val text = status() ?: return
    val colors = BugeyeTheme.colors
    VGap.H8()
    BugeyeText(
        text,
        BugeyeType.supporting,
        color = if (text.startsWith("Error")) colors.dangerText else colors.textSecondary,
    )
}

/** The editor's text as a String, built off the main thread: making a 1 MB one there drops a frame. */
private class TextCopy {
    private val lock = Mutex()
    private var chars = CharArray(0)

    suspend fun of(text: CharSequence): String = lock.withLock {
        val length = text.length
        if (chars.size < length) chars = CharArray(length + length / 8)
        TextUtils.getChars(text, 0, length, chars, 0)
        val copied = chars
        withContext(Dispatchers.Default) { String(copied, 0, length) }
    }
}

/**
 * Find over the editor's text: at once for a small body, debounced and off the main thread for a big one. It
 * reads the text in the flow rather than in composition, so a pause in typing doesn't recompose the screen.
 */
@Composable
private fun EditorFindEffect(find: FindState, checked: () -> String) {
    LaunchedEffect(find) {
        var foldedText: String? = null
        var folded: String? = null
        snapshotFlow { find.query to checked() }.collectLatest { (query, text) ->
            if (text !== foldedText) {
                foldedText = text
                folded = null
            }
            if (query.isBlank()) {
                find.publish(JsonMatches.NONE, query)
                return@collectLatest
            }
            // A new text keeps the place without scrolling; a new query goes to its match.
            val follow = query != find.searched
            if (text.length < SYNC_FIND_CHARS) {
                val fold = folded ?: JsonSearch.fold(text).also { folded = it }
                find.publish(JsonSearch.find(fold, query), query, follow)
                return@collectLatest
            }
            delay(FIND_DEBOUNCE_MS)
            val result = withContext(Dispatchers.Default) {
                JsonSearch.find(folded ?: JsonSearch.fold(text).also { folded = it }, query)
            }
            find.publish(result, query, follow)
        }
    }
}

private fun EditorInk.paint(colors: BugeyeColors) {
    tokens[JsonToken.KEY.ordinal] = colors.codeKey.toArgb()
    tokens[JsonToken.STRING.ordinal] = colors.codeString.toArgb()
    tokens[JsonToken.NUMBER.ordinal] = colors.codeNumber.toArgb()
    tokens[JsonToken.LITERAL.ordinal] = colors.codeLiteral.toArgb()
    punctuation = colors.codePunctuation.toArgb()
    plain = colors.textPrimary.toArgb()
    guide = colors.borderStrong.copy(alpha = 0.5f).toArgb()
    match = colors.searchMatch.toArgb()
    currentMatch = colors.searchMatchActive.toArgb()
    cursor = colors.accentText.toArgb()
    selection = colors.accentText.copy(alpha = 0.25f).toArgb()
}

private val EDITOR_INSET = 56.dp
