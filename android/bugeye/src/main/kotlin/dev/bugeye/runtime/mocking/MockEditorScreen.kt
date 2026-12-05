package dev.bugeye.runtime.mocking

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.network.BodySearchBar
import dev.bugeye.runtime.network.findOccurrences
import dev.bugeye.runtime.network.formatJsonOrNull
import dev.bugeye.runtime.network.highlightJson
import dev.bugeye.runtime.network.textOrNull
import dev.bugeye.runtime.network.withMatchesHighlighted
import dev.bugeye.runtime.theme.BodyText
import dev.bugeye.runtime.theme.CaptionText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.HGap
import dev.bugeye.runtime.theme.TitleText
import dev.bugeye.runtime.theme.VGap

/**
 * Editor for a single rule. [ruleId] null means "create", and [prefillFromExchangeId] seeds the
 * form from a captured call so the common case — tweak what the server actually returned — needs
 * no typing.
 */
@Composable
internal fun MockEditorScreen(
    ruleId: String?,
    prefillFromExchangeId: Long,
    onDone: () -> Unit,
) {
    val controller = BugeyeHub.instance
    if (controller == null) {
        MockEmptyState("Bugeye not running", "The controller did not register.")
        return
    }

    val existing = remember(ruleId) { ruleId?.let { controller.mockBook.findById(it) } }
    val prefill = remember(prefillFromExchangeId) {
        controller.traffic.findById(prefillFromExchangeId)
    }

    var label by remember { mutableStateOf(existing?.label ?: prefill?.path.orEmpty()) }
    var method by remember { mutableStateOf(existing?.method ?: prefill?.method.orEmpty()) }
    var pattern by remember { mutableStateOf(existing?.pattern ?: prefill?.path.orEmpty()) }
    var useRegex by remember {
        mutableStateOf(existing?.matchType == MockRule.MatchType.REGEX)
    }
    var responseCode by remember {
        mutableStateOf((existing?.responseCode ?: prefill?.responseCode ?: 200).toString())
    }
    // TextFieldValue rather than String: stepping through search hits moves the caret, and only a
    // selection the field owns will scroll the match into view.
    var responseBody by remember {
        mutableStateOf(
            TextFieldValue(existing?.responseBody ?: prefill?.responseBody?.textOrNull().orEmpty())
        )
    }
    var delay by remember { mutableStateOf((existing?.delayMillis ?: 0L).toString()) }
    var failError by remember { mutableStateOf(existing?.failWithError.orEmpty()) }

    var bodySearch by remember { mutableStateOf("") }
    val needle = bodySearch.trim()
    val bodyMatches = remember(responseBody.text, needle) {
        findOccurrences(responseBody.text, needle)
    }
    var bodyMatchIndex by remember(bodyMatches) { mutableIntStateOf(0) }
    val bodyFocus = remember { FocusRequester() }

    LaunchedEffect(bodyMatches, bodyMatchIndex) {
        val start = bodyMatches.getOrNull(bodyMatchIndex) ?: return@LaunchedEffect
        val end = (start + needle.length).coerceAtMost(responseBody.text.length)
        responseBody = responseBody.copy(selection = TextRange(start, end))
        // Focus is what makes the field scroll to the selection; without it the caret moves unseen.
        // The field only exists while the editor is open, so requesting focus is best-effort.
        runCatching { bodyFocus.requestFocus() }
    }

    val formattedBody = remember(responseBody.text) { formatJsonOrNull(responseBody.text) }
    val formatBody = {
        formattedBody?.let { pretty -> responseBody = TextFieldValue(pretty, TextRange(pretty.length)) }
        Unit
    }

    // The body editor lives on its own full-screen surface: as the only scrollable there, it avoids
    // the nested-scroll jank that a large, syntax-highlighted field causes inside the form's own
    // vertical scroll.
    var editorExpanded by remember { mutableStateOf(false) }
    if (editorExpanded) {
        BackHandler { editorExpanded = false }
        FullScreenBodyEditor(
            value = responseBody,
            onValueChange = { responseBody = autoIndentOnNewline(responseBody, it) },
            isJson = formattedBody != null,
            onFormat = formatBody,
            search = bodySearch,
            onSearchChange = { bodySearch = it },
            matches = bodyMatches,
            matchIndex = bodyMatchIndex,
            onPrev = { bodyMatchIndex-- },
            onNext = { bodyMatchIndex++ },
            needleLength = needle.length,
            focusRequester = bodyFocus,
            onDone = { editorExpanded = false },
        )
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        TitleText(
            text = if (existing == null) "New mock rule" else "Edit mock rule",
            color = MockOnSurface,
        )

        // Actions sit at the top: the response-body field can be tall, and burying Save beneath it
        // means scrolling past a wall of JSON to commit a one-character change.
        Row {
            TextButton(onClick = {
                controller.mockBook.upsert(
                    MockRule(
                        id = existing?.id ?: "rule_${System.currentTimeMillis()}",
                        label = label,
                        // A newly created rule is active immediately; editing preserves the
                        // existing on/off state rather than silently re-enabling it.
                        enabled = existing?.enabled ?: true,
                        method = method.trim().ifBlank { null },
                        matchType = if (useRegex) {
                            MockRule.MatchType.REGEX
                        } else {
                            MockRule.MatchType.CONTAINS
                        },
                        pattern = pattern.trim(),
                        responseCode = responseCode.trim().toIntOrNull() ?: 200,
                        responseBody = responseBody.text,
                        contentType = MockRule.DEFAULT_CONTENT_TYPE,
                        delayMillis = delay.trim().toLongOrNull() ?: 0L,
                        failWithError = failError.trim().ifBlank { null },
                    )
                )
                onDone()
            }) {
                CaptionText(text = "Save", color = MockAccent)
            }
            TextButton(onClick = onDone) {
                CaptionText(text = "Cancel", color = MockOnSurfaceMuted)
            }
        }
        VGap.H8()

        Field("Label", label) { label = it }
        Field("Method (blank = any)", method) { method = it }
        Field("URL pattern", pattern) { pattern = it }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = useRegex, onCheckedChange = { useRegex = it })
            HGap.W8()
            CaptionText(
                text = if (useRegex) "Regex match" else "Substring match",
                color = MockOnSurfaceMuted,
            )
        }
        VGap.H8()

        Field("Response code", responseCode) { responseCode = it }
        Field("Delay (ms)", delay) { delay = it }
        Field("Fail with error (blank = respond normally)", failError) { failError = it }

        VGap.H8()

        // The body itself is edited on a dedicated surface; the form only shows a read-only preview
        // (cheap — no text field, so the form scrolls smoothly) plus the validity chip and a way in.
        ResponseBodyPreview(
            body = responseBody.text,
            isJson = formattedBody != null,
            onEdit = { editorExpanded = true },
        )
        VGap.H24()
    }
}

/** How many characters of the body to render in the collapsed preview. */
private const val PREVIEW_CHARS = 1_200

/**
 * Read-only glimpse of the response body on the form page. Deliberately not a text field — a plain
 * (syntax-coloured) text block costs nothing to scroll past, unlike an editable field nested in the
 * form's own vertical scroll. Tapping opens the full-screen editor.
 */
@Composable
private fun ResponseBodyPreview(
    body: String,
    isJson: Boolean,
    onEdit: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CaptionText(text = "Response body", color = MockOnSurfaceMuted, modifier = Modifier.weight(1f))
        if (body.isNotBlank()) {
            CaptionText(
                text = if (isJson) "Valid JSON" else "Not JSON",
                color = if (isJson) MockSuccess else MockError,
            )
            HGap.W8()
        }
        TextButton(onClick = onEdit) {
            CaptionText(text = if (body.isBlank()) "Add body" else "Edit", color = MockAccent)
        }
    }
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onEdit),
        shape = RoundedCornerShape(10.dp),
        color = MockEditorSurface,
    ) {
        // Only the first slice is highlighted, so preview cost is fixed no matter how large the body.
        val preview = remember(body) {
            if (body.isBlank()) null else highlightJson(body.take(PREVIEW_CHARS))
        }
        if (preview == null) {
            CaptionText(
                text = "No response body. Tap to add one.",
                color = MockOnSurfaceMuted,
                modifier = Modifier.padding(12.dp),
            )
        } else {
            CaptionText(
                text = preview,
                color = MockOnSurface,
                maxLines = 12,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(12.dp),
            )
        }
    }
}

/**
 * Full-screen editor for the response body. As the only scrollable on screen it sidesteps the
 * nested-scroll jank a large highlighted field causes inside the form's vertical scroll — the field
 * takes the remaining height and scrolls internally, nothing wraps it.
 */
@Composable
private fun FullScreenBodyEditor(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    isJson: Boolean,
    onFormat: () -> Unit,
    search: String,
    onSearchChange: (String) -> Unit,
    matches: List<Int>,
    matchIndex: Int,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    needleLength: Int,
    focusRequester: FocusRequester,
    onDone: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TitleText(text = "Response body", color = MockOnSurface, modifier = Modifier.weight(1f))
            if (value.text.isNotBlank()) {
                CaptionText(
                    text = if (isJson) "Valid JSON" else "Not JSON",
                    color = if (isJson) MockSuccess else MockError,
                )
                // Formatting only makes sense for parseable JSON; disabled otherwise so it never
                // silently no-ops.
                TextButton(onClick = onFormat, enabled = isJson) {
                    CaptionText(text = "Format", color = if (isJson) MockAccent else MockOnSurfaceMuted)
                }
            }
            TextButton(onClick = onDone) {
                CaptionText(text = "Done", color = MockAccent)
            }
        }
        BodySearchBar(
            query = search,
            onQueryChange = onSearchChange,
            matchCount = matches.size,
            matchIndex = matchIndex,
            onPrev = onPrev,
            onNext = onNext,
            placeholder = "Find in response body",
        )
        VGap.H8()
        ResponseBodyField(
            value = value,
            onValueChange = onValueChange,
            matches = matches,
            needleLength = needleLength,
            focusRequester = focusRequester,
            // Fill the leftover height and be the sole scroll container on this surface.
            modifier = Modifier.fillMaxWidth().weight(1f),
        )
    }
}

/** Above this size, live syntax highlighting is skipped so keystrokes on a huge body stay smooth. */
private const val SYNTAX_HIGHLIGHT_LIMIT = 20_000

/**
 * The mock response body: a code-editor-style field. Editable, so hits cannot be navigated by
 * paging like the captured-call viewer does — every hit is tinted in place and the active one is
 * reached by moving the selection. JSON syntax colours and search-hit backgrounds are layered into
 * a single visual transformation.
 */
@Composable
private fun ResponseBodyField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    matches: List<Int>,
    needleLength: Int,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val syntaxOn = value.text.length <= SYNTAX_HIGHLIGHT_LIMIT
    // Syntax colouring is the expensive part, so compute it only when the text changes — not on
    // every layout/scroll pass the way an inline highlightJson() call inside the transformation would.
    val coloured = remember(value.text, syntaxOn) {
        if (syntaxOn) highlightJson(value.text) else AnnotatedString(value.text)
    }
    // Match backgrounds are a cheap overlay on top of the cached colouring; identity offset mapping
    // stays valid because neither step changes the character count.
    val highlighted = remember(coloured, matches, needleLength) {
        coloured.withMatchesHighlighted(matches = matches, activeIndex = -1, needleLength = needleLength)
    }
    val highlight = remember(highlighted) {
        VisualTransformation { TransformedText(highlighted, OffsetMapping.Identity) }
    }

    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = false,
        textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
        visualTransformation = highlight,
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = MockOnSurface,
            unfocusedTextColor = MockOnSurface,
            cursorColor = MockAccent,
            focusedBorderColor = MockAccent,
            unfocusedBorderColor = MockOnSurfaceMuted,
            focusedContainerColor = MockEditorSurface,
            unfocusedContainerColor = MockEditorSurface,
        ),
        modifier = modifier
            .padding(vertical = 4.dp)
            .focusRequester(focusRequester),
    )
}

/**
 * Gives the response-body field code-editor Enter behaviour. Called with the field's previous value
 * ([old]) and the value it just produced ([new]); returns [new] unchanged unless the edit was a
 * single newline inserted at the caret, in which case the new line is pre-filled with the enclosing
 * indentation.
 *
 * - Enter carries the current line's leading spaces down to the next line.
 * - Enter right after an opening `{` / `[` adds one indent level.
 * - Enter between `{` `}` (or `[` `]`) opens the pair into a block: the closing brace drops to its
 *   own line at the outer indent and the caret lands on an indented middle line.
 */
private fun autoIndentOnNewline(old: TextFieldValue, new: TextFieldValue): TextFieldValue {
    if (new.text.length != old.text.length + 1) return new
    val caret = new.selection.start
    if (caret <= 0 || new.text[caret - 1] != '\n') return new
    // Confirm the single inserted char really is this newline (guards replace-selection edits).
    if (new.text.substring(0, caret - 1) != old.text.substring(0, caret - 1)) return new

    val lineStart = new.text.lastIndexOf('\n', caret - 2).let { if (it < 0) 0 else it + 1 }
    val currentLine = new.text.substring(lineStart, caret - 1)
    val baseIndent = currentLine.takeWhile { it == ' ' }
    val opensBlock = currentLine.trimEnd().lastOrNull().let { it == '{' || it == '[' }
    val newIndent = if (opensBlock) baseIndent + INDENT_UNIT else baseIndent

    val nextChar = new.text.getOrNull(caret)
    val closesBlock = nextChar == '}' || nextChar == ']'

    val inserted = if (opensBlock && closesBlock) {
        // Expand `{|}` into three lines, caret resting on the indented middle one.
        newIndent + "\n" + baseIndent
    } else {
        newIndent
    }
    val text = new.text.substring(0, caret) + inserted + new.text.substring(caret)
    return TextFieldValue(text, TextRange(caret + newIndent.length))
}

/** Two spaces per level, matching org.json's `toString(2)` pretty-print. */
private const val INDENT_UNIT = "  "

@Composable
private fun Field(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        label = { CaptionText(text = label, color = MockOnSurfaceMuted) },
        // Material3's defaults resolve against the app theme, which renders near-black text on
        // this deliberately dark surface. Every colour is pinned explicitly.
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = MockOnSurface,
            unfocusedTextColor = MockOnSurface,
            cursorColor = MockAccent,
            focusedBorderColor = MockAccent,
            unfocusedBorderColor = MockOnSurfaceMuted,
        ),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    )
}

@Composable
internal fun MockEmptyState(title: String, detail: String) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TitleText(text = title, color = MockOnSurface)
        VGap.H8()
        BodyText(text = detail, color = MockOnSurfaceMuted)
    }
}

internal val MockCard: Color get() = BugeyeTheme.surfaceRaised
internal val MockEditorSurface: Color get() = BugeyeTheme.surface
internal val MockOnSurface: Color get() = BugeyeTheme.textPrimary
internal val MockOnSurfaceMuted: Color get() = BugeyeTheme.textSecondary
internal val MockAccent: Color get() = BugeyeTheme.accent
internal val MockSuccess: Color get() = BugeyeTheme.success
internal val MockError: Color get() = BugeyeTheme.error
