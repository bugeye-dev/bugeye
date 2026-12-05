package dev.bugeye.runtime.mocking

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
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
import dev.bugeye.mocking.FailKind
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.network.BodySearchBar
import dev.bugeye.runtime.network.findOccurrences
import dev.bugeye.runtime.network.formatJsonOrNull
import dev.bugeye.runtime.network.highlightJson
import dev.bugeye.runtime.network.textOrNull
import dev.bugeye.runtime.network.withMatchesHighlighted
import dev.bugeye.runtime.persist.SpecJson
import dev.bugeye.runtime.theme.BodyText
import dev.bugeye.runtime.theme.CaptionText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.HGap
import dev.bugeye.runtime.theme.TitleText
import dev.bugeye.runtime.theme.VGap

/** Saves the draft without its body, which [BodySaver] keeps when it is short enough. */
private val DraftSaver = Saver<MockEditorDraft, String>(
    save = { it.copy(body = "").toSavedState() },
    restore = { MockEditorDraft.fromSavedState(it) },
)

/** A body over [MockEditorDraft.MAX_SAVED_BODY] is not saved (the bundle is small) and is rebuilt from the rule. */
private val BodySaver = Saver<TextFieldValue, String>(
    save = { it.text.takeIf { text -> text.length <= MockEditorDraft.MAX_SAVED_BODY } },
    restore = { TextFieldValue(it) },
)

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

    // After process death the rule store is still loading. Looking the rule up before then would find
    // nothing, and Save would create a second rule instead of editing this one.
    val loaded by controller.mockBook.isLoaded.collectAsState()
    if (ruleId != null && !loaded) {
        MockEmptyState("Loading", "Reading the saved rules.")
        return
    }
    val existing = remember(ruleId) { ruleId?.let { controller.mockBook.findById(it) } }
    val prefill = remember(prefillFromExchangeId) {
        controller.traffic.findById(prefillFromExchangeId)
    }

    // Saved state, so a half-edited rule survives rotation and process death.
    var draft by rememberSaveable(ruleId, prefillFromExchangeId, stateSaver = DraftSaver) {
        mutableStateOf(MockEditorDraft.from(existing, prefill))
    }
    // TextFieldValue rather than String: stepping through search hits moves the caret, and only a
    // selection the field owns will scroll the match into view.
    val initialBody = remember(ruleId, prefillFromExchangeId) { MockEditorDraft.from(existing, prefill).body }
    var responseBody by rememberSaveable(ruleId, prefillFromExchangeId, stateSaver = BodySaver) {
        mutableStateOf(TextFieldValue(initialBody))
    }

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

    val complete = draft.copy(body = responseBody.text)
    val problem = complete.problem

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
            TextButton(
                enabled = problem == null,
                onClick = {
                    // A newly created rule is active immediately; editing keeps the rule's on/off
                    // state as it is now, not as it was when this screen opened.
                    val id = existing?.id ?: SpecJson.newId()
                    val enabled = controller.mockBook.findById(id)?.enabled ?: existing?.enabled ?: true
                    val rule = complete.toRule(id = id, enabled = enabled)
                    if (rule != null) {
                        controller.mockBook.upsert(rule)
                        onDone()
                    }
                },
            ) {
                CaptionText(text = "Save", color = if (problem == null) MockAccent else MockOnSurfaceMuted)
            }
            TextButton(onClick = onDone) {
                CaptionText(text = "Cancel", color = MockOnSurfaceMuted)
            }
        }
        if (problem != null && complete.pattern.isNotBlank()) {
            CaptionText(text = problem, color = MockError, modifier = Modifier.padding(horizontal = 12.dp))
        }
        VGap.H8()

        Field("Name", draft.name) { draft = draft.copy(name = it) }

        SectionLabel("Method")
        val methods = remember(draft.method) {
            MockEditorDraft.METHODS + draft.method.takeIf { it !in MockEditorDraft.METHODS }.let { listOfNotNull(it) }
        }
        ChoiceRow(methods, methods.indexOf(draft.method), { it }) { draft = draft.copy(method = methods[it]) }

        SectionLabel("URL match")
        ChoiceRow(MockMatchType.entries, draft.urlType.ordinal, { it.label }) { draft = draft.copy(urlType = MockMatchType.entries[it]) }
        Field("URL (compared with the full URL)", draft.pattern) { draft = draft.copy(pattern = it) }
        if (existing?.isRegexTooSlow == true && draft.urlType == MockMatchType.REGEX && draft.pattern.trim() == existing.match.url.value) {
            CaptionText(text = "This pattern is too slow and is ignored.", color = MockOnSurfaceMuted)
        }
        if (existing?.isRegexBroken == true && draft.urlType == MockMatchType.REGEX && draft.pattern.trim() == existing.match.url.value) {
            CaptionText(text = "This pattern failed while matching and is ignored.", color = MockOnSurfaceMuted)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = draft.caseSensitive, onCheckedChange = { draft = draft.copy(caseSensitive = it) })
            HGap.W8()
            CaptionText(text = "Case sensitive", color = MockOnSurfaceMuted)
        }

        SectionLabel("Query must include")
        PairEditor(
            rows = draft.query,
            addLabel = "Add query condition",
            namePlaceholder = "name",
            valuePlaceholder = "any value",
            onChange = { draft = draft.copy(query = it) },
            onAdd = { draft = draft.copy(query = draft.query + PairRow(draft.nextRowKey), nextRowKey = draft.nextRowKey + 1) },
        )

        SectionLabel("Request headers must include")
        PairEditor(
            rows = draft.headerConditions,
            addLabel = "Add header condition",
            namePlaceholder = "name",
            valuePlaceholder = "any value",
            onChange = { draft = draft.copy(headerConditions = it) },
            onAdd = {
                draft = draft.copy(headerConditions = draft.headerConditions + PairRow(draft.nextRowKey), nextRowKey = draft.nextRowKey + 1)
            },
        )

        SectionLabel("Action")
        ChoiceRow(ActionKind.entries, draft.action.ordinal, { it.label }) { draft = draft.copy(action = ActionKind.entries[it]) }

        when (draft.action) {
            ActionKind.RESPOND -> {
                Field("Status code", draft.status) { draft = draft.copy(status = it) }
                SectionLabel("Response headers")
                PairEditor(
                    rows = draft.responseHeaders,
                    addLabel = "Add header",
                    namePlaceholder = "Content-Type",
                    valuePlaceholder = "application/json",
                    onChange = { draft = draft.copy(responseHeaders = it) },
                    onAdd = {
                        draft = draft.copy(responseHeaders = draft.responseHeaders + PairRow(draft.nextRowKey), nextRowKey = draft.nextRowKey + 1)
                    },
                )
                SectionLabel("Body is")
                ChoiceRow(
                    MockBodyEncoding.entries,
                    draft.bodyEncoding.ordinal,
                    { if (it == MockBodyEncoding.UTF8) "Text" else "Base64" },
                ) { draft = draft.copy(bodyEncoding = MockBodyEncoding.entries[it]) }
                VGap.H8()
                // The body itself is edited on a dedicated surface; the form only shows a read-only
                // preview (cheap — no text field, so the form scrolls smoothly) plus the validity
                // chip and a way in.
                ResponseBodyPreview(
                    body = responseBody.text,
                    isJson = formattedBody != null,
                    onEdit = { editorExpanded = true },
                )
            }

            ActionKind.FAIL -> {
                SectionLabel("Error")
                FailKind.entries.forEach { kind ->
                    ChoiceLine(kind.label(), selected = draft.failure == kind) { draft = draft.copy(failure = kind) }
                }
                Field(
                    if (draft.failure == FailKind.CUSTOM) "Error message (required)" else "Error message (blank = the usual wording)",
                    draft.failureMessage,
                ) { draft = draft.copy(failureMessage = it) }
            }

            ActionKind.PASSTHROUGH -> CaptionText(
                text = "The call goes to the network unchanged. Add a delay to simulate a slow connection.",
                color = MockOnSurfaceMuted,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }

        Field("Delay (ms, at most 60000)", draft.delay) { draft = draft.copy(delay = it) }
        VGap.H24()
    }
}

/** A small caption above a group of controls. */
@Composable
private fun SectionLabel(text: String) {
    VGap.H12()
    CaptionText(text = text, color = MockOnSurfaceMuted)
    VGap.H4()
}

/** A horizontally scrolling row of mutually exclusive choices. */
@Composable
private fun <T> ChoiceRow(options: List<T>, selected: Int, label: (T) -> String, onSelect: (Int) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEachIndexed { index, option ->
            val isSelected = index == selected
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (isSelected) MockAccent.copy(alpha = 0.25f) else MockCard,
                modifier = Modifier.clickable { onSelect(index) },
            ) {
                CaptionText(
                    text = label(option),
                    color = if (isSelected) MockAccent else MockOnSurfaceMuted,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
}

/** One choice of a vertical list. */
@Composable
private fun ChoiceLine(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CaptionText(text = if (selected) "●" else "○", color = if (selected) MockAccent else MockOnSurfaceMuted)
        HGap.W8()
        CaptionText(text = label, color = if (selected) MockOnSurface else MockOnSurfaceMuted)
    }
}

/** A list of name/value lines with Add and per-line Remove. */
@Composable
private fun PairEditor(
    rows: List<PairRow>,
    addLabel: String,
    namePlaceholder: String,
    valuePlaceholder: String,
    onChange: (List<PairRow>) -> Unit,
    onAdd: () -> Unit,
) {
    rows.forEach { row ->
        key(row.key) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PairField(row.name, namePlaceholder, Modifier.weight(1f)) { text ->
                    onChange(rows.map { if (it.key == row.key) it.copy(name = text) else it })
                }
                HGap.W8()
                PairField(row.value, valuePlaceholder, Modifier.weight(1f)) { text ->
                    onChange(rows.map { if (it.key == row.key) it.copy(value = text) else it })
                }
                TextButton(onClick = { onChange(rows.filterNot { it.key == row.key }) }) {
                    CaptionText(text = "Remove", color = MockError)
                }
            }
        }
    }
    TextButton(onClick = onAdd) {
        CaptionText(text = addLabel, color = MockAccent)
    }
}

@Composable
private fun PairField(value: String, placeholder: String, modifier: Modifier, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        placeholder = { CaptionText(text = placeholder, color = MockOnSurfaceMuted) },
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = MockOnSurface,
            unfocusedTextColor = MockOnSurface,
            cursorColor = MockAccent,
            focusedBorderColor = MockAccent,
            unfocusedBorderColor = MockOnSurfaceMuted,
        ),
        modifier = modifier.padding(vertical = 2.dp),
    )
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
