package dev.bugeye.runtime.mocking

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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
import dev.bugeye.runtime.theme.BugeyeSwitch
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.CaptionText
import dev.bugeye.runtime.theme.HGap
import dev.bugeye.runtime.theme.TitleText
import dev.bugeye.runtime.theme.VGap

private val DraftSaver = Saver<MockEditorDraft, String>(
    save = { it.copy(body = "").toSavedState() },
    restore = { MockEditorDraft.fromSavedState(it) },
)

private val BodySaver = Saver<TextFieldValue, String>(
    save = { it.text.takeIf { text -> text.length <= MockEditorDraft.MAX_SAVED_BODY } },
    restore = { TextFieldValue(it) },
)

@Composable
internal fun MockEditorScreen(
    ruleId: String?,
    prefillFromExchangeId: Long,
    onDone: () -> Unit,
    onCancel: () -> Unit,
    onDirtyChange: (Boolean) -> Unit,
) {
    val controller = BugeyeHub.instance
    if (controller == null) {
        MockEmptyState("Bugeye not running", "The controller did not register.")
        return
    }

    // After process death the store still loads, so a lookup now would make Save add a second rule.
    val loaded by controller.mockBook.isLoaded.collectAsState()
    if (ruleId != null && !loaded) {
        MockEmptyState("Loading", "Reading the saved rules.")
        return
    }
    val existing = remember(ruleId) { ruleId?.let { controller.mockBook.findById(it) } }
    val prefill = remember(prefillFromExchangeId) {
        controller.traffic.findById(prefillFromExchangeId)
    }

    var draft by rememberSaveable(ruleId, prefillFromExchangeId, stateSaver = DraftSaver) {
        mutableStateOf(MockEditorDraft.from(existing, prefill))
    }
    // TextFieldValue, not String, because only a selection the field owns scrolls into view.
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
        // Without focus the field won't scroll to the selection.
        runCatching { bodyFocus.requestFocus() }
    }

    val formattedBody = remember(responseBody.text) { formatJsonOrNull(responseBody.text) }
    val formatBody = {
        formattedBody?.let { pretty -> responseBody = TextFieldValue(pretty, TextRange(pretty.length)) }
        Unit
    }

    // The body field must be the only scrollable, or it janks inside the form.
    var editorExpanded by remember { mutableStateOf(false) }
    // Hoisted so the form keeps its place while the body editor covers it.
    val formScroll = rememberScrollState()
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

    // Sections that hold values start open; the rest stay folded until asked for.
    var queryOpen by rememberSaveable(ruleId, prefillFromExchangeId) { mutableStateOf(draft.query.isNotEmpty()) }
    var headersOpen by rememberSaveable(ruleId, prefillFromExchangeId) {
        mutableStateOf(draft.headerConditions.isNotEmpty())
    }
    var caseOpen by rememberSaveable(ruleId, prefillFromExchangeId) { mutableStateOf(draft.caseSensitive) }
    var responseHeadersOpen by rememberSaveable(ruleId, prefillFromExchangeId) {
        mutableStateOf(draft.hasCustomResponseHeaders)
    }

    val complete = draft.copy(body = responseBody.text)
    val baseline = remember(ruleId, prefillFromExchangeId) { MockEditorDraft.from(existing, prefill) }
    // The row counter only grows, so adding and removing a row must not count as an edit.
    val dirty = complete.copy(nextRowKey = 0) != baseline.copy(nextRowKey = 0)
    LaunchedEffect(dirty) { onDirtyChange(dirty) }
    DisposableEffect(Unit) { onDispose { onDirtyChange(false) } }
    val problem = complete.problem

    val save = {
        val id = existing?.id ?: SpecJson.newId()
        val enabled = controller.mockBook.findById(id)?.enabled ?: existing?.enabled ?: true
        val rule = complete.toRule(id = id, enabled = enabled)
        if (rule != null) {
            controller.mockBook.upsert(rule)
            onDone()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .weight(1f)
            .verticalScroll(formScroll)
            .padding(16.dp),
    ) {
        complete.summary?.let {
            CaptionText(text = it, color = MockAccent, maxLines = 2, overflow = TextOverflow.Ellipsis)
            VGap.H4()
        }
        Field("Name", draft.name) { draft = draft.copy(name = it) }

        SectionLabel("Method")
        val methods = remember(draft.method) {
            MockEditorDraft.METHODS + draft.method.takeIf { it !in MockEditorDraft.METHODS }.let { listOfNotNull(it) }
        }
        ChoiceRow(methods, methods.indexOf(draft.method), { it }) { draft = draft.copy(method = methods[it]) }

        SectionLabel("URL match")
        ChoiceRow(MockMatchType.entries, draft.urlType.ordinal, { it.label }) {
            draft =
                draft.copy(urlType = MockMatchType.entries[it])
        }
        Field("URL (compared with the full URL)", draft.pattern) { draft = draft.copy(pattern = it) }
        if (existing?.isRegexTooSlow == true && draft.urlType == MockMatchType.REGEX &&
            draft.pattern.trim() == existing.match.url.value
        ) {
            CaptionText(text = "This pattern is too slow and is ignored.", color = MockOnSurfaceMuted)
        }
        if (existing?.isRegexBroken == true && draft.urlType == MockMatchType.REGEX &&
            draft.pattern.trim() == existing.match.url.value
        ) {
            CaptionText(text = "This pattern failed while matching and is ignored.", color = MockOnSurfaceMuted)
        }
        Disclosure("Case sensitive", if (draft.caseSensitive) "On" else null, caseOpen) { caseOpen = !caseOpen }
        if (caseOpen) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BugeyeSwitch(
                    checked = draft.caseSensitive,
                    onCheckedChange = { draft = draft.copy(caseSensitive = it) },
                )
                HGap.W8()
                CaptionText(text = "Match the URL's letter case exactly", color = MockOnSurfaceMuted)
            }
        }

        Disclosure("Query conditions", draft.query.count { it.name.isNotBlank() }.takeIf { it > 0 }?.toString(), queryOpen) {
            queryOpen = !queryOpen
        }
        if (queryOpen) PairEditor(
            rows = draft.query,
            addLabel = "Add query condition",
            namePlaceholder = "name",
            valuePlaceholder = "any value",
            onChange = { draft = draft.copy(query = it) },
            onAdd = {
                draft =
                    draft.copy(query = draft.query + PairRow(draft.nextRowKey), nextRowKey = draft.nextRowKey + 1)
            },
        )

        Disclosure(
            "Request headers",
            draft.headerConditions.count { it.name.isNotBlank() }.takeIf { it > 0 }?.toString(),
            headersOpen,
        ) { headersOpen = !headersOpen }
        if (headersOpen) PairEditor(
            rows = draft.headerConditions,
            addLabel = "Add header condition",
            namePlaceholder = "name",
            valuePlaceholder = "any value",
            onChange = { draft = draft.copy(headerConditions = it) },
            onAdd = {
                draft =
                    draft.copy(
                        headerConditions = draft.headerConditions + PairRow(draft.nextRowKey),
                        nextRowKey =
                            draft.nextRowKey + 1,
                    )
            },
        )

        SectionLabel("Action")
        ChoiceRow(ActionKind.entries, draft.action.ordinal, { it.label }) {
            draft =
                draft.copy(action = ActionKind.entries[it])
        }

        when (draft.action) {
            ActionKind.RESPOND -> {
                Field("Status code", draft.status) { draft = draft.copy(status = it) }
                Disclosure(
                    "Response headers",
                    draft.responseHeaders.count { it.name.isNotBlank() }.takeIf { it > 0 }?.toString(),
                    responseHeadersOpen,
                ) { responseHeadersOpen = !responseHeadersOpen }
                if (responseHeadersOpen) PairEditor(
                    rows = draft.responseHeaders,
                    addLabel = "Add header",
                    namePlaceholder = "Content-Type",
                    valuePlaceholder = "application/json",
                    onChange = { draft = draft.copy(responseHeaders = it) },
                    onAdd = {
                        draft =
                            draft.copy(
                                responseHeaders = draft.responseHeaders + PairRow(draft.nextRowKey),
                                nextRowKey =
                                    draft.nextRowKey + 1,
                            )
                    },
                )
                SectionLabel("Body is")
                ChoiceRow(
                    MockBodyEncoding.entries,
                    draft.bodyEncoding.ordinal,
                    { if (it == MockBodyEncoding.UTF8) "Text" else "Base64" },
                ) { draft = draft.copy(bodyEncoding = MockBodyEncoding.entries[it]) }
                VGap.H8()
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
                    if (draft.failure ==
                        FailKind.CUSTOM
                    ) {
                        "Error message (required)"
                    } else {
                        "Error message (blank = the usual wording)"
                    },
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
    ActionBar(
        problem = problem?.takeIf { complete.pattern.isNotBlank() },
        canSave = problem == null,
        onSave = save,
        onCancel = onCancel,
    )
    }
}

/** Pinned under the form so Save and Cancel never scroll away. */
@Composable
private fun ActionBar(problem: String?, canSave: Boolean, onSave: () -> Unit, onCancel: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MockEditorSurface)
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (problem != null) {
            CaptionText(text = problem, color = MockError, modifier = Modifier.weight(1f))
        } else {
            Spacer(Modifier.weight(1f))
        }
        TextButton(onClick = onCancel) {
            CaptionText(text = "Cancel", color = MockOnSurfaceMuted)
        }
        TextButton(enabled = canSave, onClick = onSave) {
            CaptionText(text = "Save", color = if (canSave) MockAccent else MockOnSurfaceMuted)
        }
    }
}

/** A folded section header; [badge] says how much is set inside. */
@Composable
private fun Disclosure(title: String, badge: String?, expanded: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CaptionText(text = title, color = MockOnSurfaceMuted, modifier = Modifier.weight(1f))
        if (badge != null) {
            CaptionText(text = badge, color = MockAccent)
            HGap.W8()
        }
        CaptionText(text = if (expanded) "Hide" else "Show", color = MockOnSurfaceMuted)
    }
}

@Composable
private fun SectionLabel(text: String) {
    VGap.H12()
    CaptionText(text = text, color = MockOnSurfaceMuted)
    VGap.H4()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ChoiceRow(options: List<T>, selected: Int, label: (T) -> String, onSelect: (Int) -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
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

@Composable
private fun ChoiceLine(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
            colors = RadioButtonDefaults.colors(
                selectedColor = MockAccent,
                unselectedColor = MockOnSurfaceMuted,
            ),
        )
        HGap.W8()
        CaptionText(text = label, color = if (selected) MockOnSurface else MockOnSurfaceMuted)
    }
}

@Composable
private fun PairEditor(
    rows: List<PairRow>,
    addLabel: String,
    namePlaceholder: String,
    valuePlaceholder: String,
    onChange: (List<PairRow>) -> Unit,
    onAdd: () -> Unit,
) {
    // At large font scales the name and value cannot share a line without clipping.
    val stacked = LocalDensity.current.fontScale >= STACK_FONT_SCALE
    rows.forEach { row ->
        key(row.key) {
            val rename = { text: String -> onChange(rows.map { if (it.key == row.key) it.copy(name = text) else it }) }
            val revalue = { text: String ->
                onChange(
                    rows.map {
                        if (it.key ==
                            row.key
                        ) {
                            it.copy(value = text)
                        } else {
                            it
                        }
                    },
                )
            }
            val remove = { onChange(rows.filterNot { it.key == row.key }) }
            if (stacked) {
                // Remove sits under its own pair, so it cannot be read as belonging to a neighbour.
                Column(modifier = Modifier.fillMaxWidth()) {
                    PairField(row.name, namePlaceholder, Modifier.fillMaxWidth(), rename)
                    PairField(row.value, valuePlaceholder, Modifier.fillMaxWidth(), revalue)
                    TextButton(onClick = remove, modifier = Modifier.align(Alignment.End)) {
                        CaptionText(text = "Remove", color = MockError)
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PairField(row.name, namePlaceholder, Modifier.weight(1f), rename)
                    HGap.W8()
                    PairField(row.value, valuePlaceholder, Modifier.weight(1.6f), revalue)
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clickable(role = Role.Button, onClick = remove)
                            .semantics { contentDescription = "Remove" },
                        contentAlignment = Alignment.Center,
                    ) {
                        CaptionText(text = "✕", color = MockError)
                    }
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
        textStyle = TextStyle(fontSize = 13.sp),
        placeholder = { CaptionText(text = placeholder, color = MockOnSurfaceMuted, maxLines = 1) },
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

private const val STACK_FONT_SCALE = 1.3f

private const val PREVIEW_CHARS = 1_200

@Composable
private fun ResponseBodyPreview(body: String, isJson: Boolean, onEdit: () -> Unit) {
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
            modifier = Modifier.fillMaxWidth().weight(1f),
        )
    }
}

private const val SYNTAX_HIGHLIGHT_LIMIT = 20_000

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
    val coloured = remember(value.text, syntaxOn) {
        if (syntaxOn) highlightJson(value.text) else AnnotatedString(value.text)
    }
    // Identity offset mapping is valid because neither step changes the character count.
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

private fun autoIndentOnNewline(old: TextFieldValue, new: TextFieldValue): TextFieldValue {
    if (new.text.length != old.text.length + 1) return new
    val caret = new.selection.start
    if (caret <= 0 || new.text[caret - 1] != '\n') return new
    // Replace-selection edits can also insert a newline char, so guard against them.
    if (new.text.substring(0, caret - 1) != old.text.substring(0, caret - 1)) return new

    val lineStart = new.text.lastIndexOf('\n', caret - 2).let { if (it < 0) 0 else it + 1 }
    val currentLine = new.text.substring(lineStart, caret - 1)
    val baseIndent = currentLine.takeWhile { it == ' ' }
    val opensBlock = currentLine.trimEnd().lastOrNull().let { it == '{' || it == '[' }
    val newIndent = if (opensBlock) baseIndent + INDENT_UNIT else baseIndent

    val nextChar = new.text.getOrNull(caret)
    val closesBlock = nextChar == '}' || nextChar == ']'

    val inserted = if (opensBlock && closesBlock) {
        newIndent + "\n" + baseIndent
    } else {
        newIndent
    }
    val text = new.text.substring(0, caret) + inserted + new.text.substring(caret)
    return TextFieldValue(text, TextRange(caret + newIndent.length))
}

private const val INDENT_UNIT = "  "

@Composable
private fun Field(label: String, value: String, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        label = { CaptionText(text = label, color = MockOnSurfaceMuted) },
        // Material3 defaults give near-black text on this dark surface.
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

internal val MockCard: Color get() = BugeyeTheme.colors.surface
internal val MockEditorSurface: Color get() = BugeyeTheme.colors.surface
internal val MockOnSurface: Color get() = BugeyeTheme.colors.textPrimary
internal val MockOnSurfaceMuted: Color get() = BugeyeTheme.colors.textSecondary
internal val MockAccent: Color get() = BugeyeTheme.colors.accentText
internal val MockSuccess: Color get() = BugeyeTheme.colors.successText
internal val MockError: Color get() = BugeyeTheme.colors.dangerText
