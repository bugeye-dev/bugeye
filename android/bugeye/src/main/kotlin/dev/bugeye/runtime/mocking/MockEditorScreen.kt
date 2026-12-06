package dev.bugeye.runtime.mocking

import android.graphics.Outline
import android.widget.Button
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.bugeye.Bugeye
import dev.bugeye.mocking.FailKind
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.network.BodySearchBar
import dev.bugeye.runtime.network.findOccurrences
import dev.bugeye.runtime.network.formatJsonOrNull
import dev.bugeye.runtime.network.highlightJson
import dev.bugeye.runtime.network.withMatchesHighlighted
import dev.bugeye.runtime.persist.SpecJson
import dev.bugeye.runtime.theme.BugeyeButton
import dev.bugeye.runtime.theme.BugeyeField
import dev.bugeye.runtime.theme.BugeyeRadius
import dev.bugeye.runtime.theme.BugeyeSwitch
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.ButtonSize
import dev.bugeye.runtime.theme.ButtonStyle
import dev.bugeye.runtime.theme.Callout
import dev.bugeye.runtime.theme.Chip
import dev.bugeye.runtime.theme.DisclosureChevron
import dev.bugeye.runtime.theme.Divider
import dev.bugeye.runtime.theme.EmptyState
import dev.bugeye.runtime.theme.FooterBar
import dev.bugeye.runtime.theme.Icon
import dev.bugeye.runtime.theme.ListCard
import dev.bugeye.runtime.theme.PillKind
import dev.bugeye.runtime.theme.StatusPill
import dev.bugeye.runtime.theme.StepCard
import dev.bugeye.runtime.theme.Symbol
import dev.bugeye.runtime.theme.Tag
import dev.bugeye.runtime.theme.ToneKind
import dev.bugeye.runtime.theme.VGap
import java.net.URL
import kotlin.math.min
import kotlinx.coroutines.delay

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

    val colors = BugeyeTheme.colors
    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(formScroll)
                .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            complete.summary?.let { Callout(Symbol.Rule, ToneKind.Accent, "This rule", it) }

            StepCard(number = 1, title = "When a call matches", hint = "The first enabled rule that matches wins.") {
                BugeyeField(value = draft.name, onValueChange = { draft = draft.copy(name = it) }, label = "Name")
                SectionLabel("Method")
                val methods = remember(draft.method) {
                    MockEditorDraft.METHODS +
                        draft.method.takeIf { it !in MockEditorDraft.METHODS }.let { listOfNotNull(it) }
                }
                ChoiceRow(methods, methods.indexOf(draft.method), { it }) { draft = draft.copy(method = methods[it]) }

                SectionLabel("URL match")
                ChoiceRow(MockMatchType.entries, draft.urlType.ordinal, { it.label }) {
                    draft = draft.copy(urlType = MockMatchType.entries[it])
                }
                VGap.H12()
                BugeyeField(
                    value = draft.pattern,
                    onValueChange = { draft = draft.copy(pattern = it) },
                    label = "URL (compared with the full URL)",
                    mono = true,
                )
                if (existing?.isRegexTooSlow == true && draft.urlType == MockMatchType.REGEX &&
                    draft.pattern.trim() == existing.match.url.value
                ) {
                    VGap.H4()
                    BugeyeText(
                        "This pattern is too slow and is ignored.",
                        BugeyeType.supporting,
                        color = MockOnSurfaceMuted,
                    )
                }
                if (existing?.isRegexBroken == true && draft.urlType == MockMatchType.REGEX &&
                    draft.pattern.trim() == existing.match.url.value
                ) {
                    VGap.H4()
                    BugeyeText(
                        "This pattern failed while matching and is ignored.",
                        BugeyeType.supporting,
                        color = MockOnSurfaceMuted,
                    )
                }
                Divider(modifier = Modifier.padding(top = 12.dp))
                Disclosure("Case sensitive", if (draft.caseSensitive) "On" else null, caseOpen) { caseOpen = !caseOpen }
                if (caseOpen) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        BugeyeSwitch(
                            checked = draft.caseSensitive,
                            onCheckedChange = { draft = draft.copy(caseSensitive = it) },
                        )
                        BugeyeText(
                            "Match the URL's letter case exactly",
                            BugeyeType.supporting,
                            color = MockOnSurfaceMuted,
                        )
                    }
                }
                Divider()
                Disclosure(
                    "Query conditions",
                    draft.query.count {
                        it.name.isNotBlank()
                    }.takeIf { it > 0 }?.toString(),
                    queryOpen,
                ) {
                    queryOpen = !queryOpen
                }
                if (queryOpen) {
                    PairEditor(
                        rows = draft.query,
                        addLabel = "Add query condition",
                        namePlaceholder = "name",
                        valuePlaceholder = "any value",
                        onChange = { draft = draft.copy(query = it) },
                        onAdd = {
                            draft =
                                draft.copy(
                                    query = draft.query + PairRow(draft.nextRowKey),
                                    nextRowKey =
                                        draft.nextRowKey + 1,
                                )
                        },
                    )
                }
                Divider()
                Disclosure(
                    "Request headers",
                    draft.headerConditions.count { it.name.isNotBlank() }.takeIf { it > 0 }?.toString(),
                    headersOpen,
                ) { headersOpen = !headersOpen }
                if (headersOpen) {
                    PairEditor(
                        rows = draft.headerConditions,
                        addLabel = "Add header condition",
                        namePlaceholder = "name",
                        valuePlaceholder = "any value",
                        onChange = { draft = draft.copy(headerConditions = it) },
                        onAdd = {
                            draft = draft.copy(
                                headerConditions = draft.headerConditions + PairRow(draft.nextRowKey),
                                nextRowKey = draft.nextRowKey + 1,
                            )
                        },
                    )
                }
            }

            StepCard(number = 2, title = "Then") {
                ChoiceRow(ActionKind.entries, draft.action.ordinal, { it.label }) {
                    draft = draft.copy(action = ActionKind.entries[it])
                }
                VGap.H12()
                when (draft.action) {
                    ActionKind.RESPOND -> {
                        BugeyeField(
                            value = draft.status,
                            onValueChange = { draft = draft.copy(status = it) },
                            label = "Status code",
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        )
                        Divider(modifier = Modifier.padding(top = 12.dp))
                        Disclosure(
                            "Response headers",
                            draft.responseHeaders.count { it.name.isNotBlank() }.takeIf { it > 0 }?.toString(),
                            responseHeadersOpen,
                        ) { responseHeadersOpen = !responseHeadersOpen }
                        if (responseHeadersOpen) {
                            PairEditor(
                                rows = draft.responseHeaders,
                                addLabel = "Add header",
                                namePlaceholder = "Content-Type",
                                valuePlaceholder = "application/json",
                                onChange = { draft = draft.copy(responseHeaders = it) },
                                onAdd = {
                                    draft = draft.copy(
                                        responseHeaders = draft.responseHeaders + PairRow(draft.nextRowKey),
                                        nextRowKey = draft.nextRowKey + 1,
                                    )
                                },
                            )
                        }
                        Divider()
                        SectionLabel("Body is")
                        ChoiceRow(
                            MockBodyEncoding.entries,
                            draft.bodyEncoding.ordinal,
                            { if (it == MockBodyEncoding.UTF8) "Text" else "Base64" },
                        ) { draft = draft.copy(bodyEncoding = MockBodyEncoding.entries[it]) }
                        VGap.H12()
                        ResponseBodyPreview(
                            body = responseBody.text,
                            isJson = formattedBody != null,
                            onEdit = { editorExpanded = true },
                        )
                    }

                    ActionKind.FAIL -> {
                        SectionLabel("Error")
                        ListCard {
                            FailKind.entries.forEachIndexed { index, kind ->
                                ChoiceLine(
                                    kind.label(),
                                    selected = draft.failure == kind,
                                    divider =
                                        index < FailKind.entries.lastIndex,
                                ) {
                                    draft = draft.copy(failure = kind)
                                }
                            }
                        }
                        VGap.H12()
                        BugeyeField(
                            value = draft.failureMessage,
                            onValueChange = { draft = draft.copy(failureMessage = it) },
                            label = if (draft.failure == FailKind.CUSTOM) {
                                "Error message (required)"
                            } else {
                                "Error message (blank = the usual wording)"
                            },
                        )
                    }

                    ActionKind.PASSTHROUGH -> BugeyeText(
                        "The call goes to the network unchanged. Add a delay to simulate a slow connection.",
                        BugeyeType.supporting,
                        color = MockOnSurfaceMuted,
                        overflow = TextOverflow.Visible,
                    )
                }
                VGap.H12()
                BugeyeField(
                    value = draft.delay,
                    onValueChange = { draft = draft.copy(delay = it) },
                    label = "Delay (ms, at most 60000)",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
        }
        FooterBar {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val shownProblem = problem?.takeIf { complete.pattern.isNotBlank() }
                if (shownProblem != null) {
                    BugeyeText(
                        shownProblem,
                        BugeyeType.supporting,
                        color = colors.dangerText,
                        overflow = TextOverflow.Visible,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    BugeyeButton("Cancel", onCancel, style = ButtonStyle.Ghost, modifier = Modifier.weight(1f))
                    BugeyeButton("Save", save, enabled = problem == null, modifier = Modifier.weight(2f))
                }
            }
        }
    }
}

/** A folded section header; [badge] says how much is set inside. */
@Composable
private fun Disclosure(title: String, badge: String?, expanded: Boolean, onToggle: () -> Unit) {
    val colors = BugeyeTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BugeyeText(title, BugeyeType.bodyStrong, modifier = Modifier.weight(1f))
        if (badge != null) Tag(badge, colors.tagAccent)
        DisclosureChevron(expanded, colors.textTertiary)
    }
}

@Composable
private fun SectionLabel(text: String) {
    VGap.H12()
    BugeyeText(text, BugeyeType.supportingStrong, color = MockOnSurfaceMuted)
    VGap.H6()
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
            Chip(label(option), selected = index == selected, onClick = { onSelect(index) })
        }
    }
}

@Composable
private fun ChoiceLine(label: String, selected: Boolean, divider: Boolean, onClick: () -> Unit) {
    val colors = BugeyeTheme.colors
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BugeyeText(
                label,
                BugeyeType.bodyStrong,
                color = if (selected) colors.textPrimary else colors.textSecondary,
                modifier = Modifier.weight(1f),
            )
            if (selected) Icon(Symbol.Check, colors.accentText, size = 18.dp)
        }
        if (divider) Divider(modifier = Modifier.padding(start = 12.dp))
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
    val colors = BugeyeTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
        rows.forEach { row ->
            key(row.key) {
                val rename = { text: String ->
                    onChange(
                        rows.map {
                            if (it.key ==
                                row.key
                            ) {
                                it.copy(name = text)
                            } else {
                                it
                            }
                        },
                    )
                }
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
                    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        BugeyeField(row.name, rename, placeholder = namePlaceholder, mono = true)
                        BugeyeField(row.value, revalue, placeholder = valuePlaceholder, mono = true)
                        BugeyeButton(
                            "Remove",
                            remove,
                            style = ButtonStyle.Ghost,
                            size = ButtonSize.Small,
                            destructive = true,
                            modifier = Modifier.align(Alignment.End),
                        )
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        BugeyeField(
                            row.name,
                            rename,
                            modifier = Modifier.weight(1f),
                            placeholder = namePlaceholder,
                            mono = true,
                        )
                        BugeyeField(
                            row.value,
                            revalue,
                            modifier = Modifier.weight(1.6f),
                            placeholder = valuePlaceholder,
                            mono = true,
                        )
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clickable(role = Role.Button, onClick = remove)
                                .semantics { contentDescription = "Remove" },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Symbol.Close, colors.textTertiary, size = 18.dp) }
                    }
                }
            }
        }
        BugeyeButton(addLabel, onAdd, style = ButtonStyle.Outline, size = ButtonSize.Small, leading = Symbol.Add)
    }
}

private const val STACK_FONT_SCALE = 1.3f

private const val PREVIEW_CHARS = 1_200

@Composable
private fun ResponseBodyPreview(body: String, isJson: Boolean, onEdit: () -> Unit) {
    val colors = BugeyeTheme.colors
    val preview = remember(body) {
        if (body.isBlank()) {
            AnnotatedString(
                "No response body. Tap to add one.",
            )
        } else {
            highlightJson(body.take(PREVIEW_CHARS))
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BugeyeText(
            "Response body",
            BugeyeType.supportingStrong,
            color = MockOnSurfaceMuted,
            modifier = Modifier.weight(1f),
        )
        if (body.isNotBlank()) {
            StatusPill(if (isJson) "Valid JSON" else "Not JSON", if (isJson) PillKind.Active else PillKind.Live)
        }
        BugeyeButton(
            if (body.isBlank()) "Add body" else "Edit",
            onEdit,
            style = ButtonStyle.Ghost,
            size = ButtonSize.Small,
        )
    }
    VGap.H8()
    Box(
        modifier = Modifier.fillMaxWidth().clip(
            RoundedCornerShape(BugeyeRadius.sm),
        ).background(colors.subtle).clickable(onClick = onEdit).padding(12.dp),
    ) {
        BugeyeText(
            preview,
            BugeyeType.mono,
            color = if (body.isBlank()) MockOnSurfaceMuted else MockOnSurface,
            maxLines = 12,
            overflow = TextOverflow.Ellipsis,
        )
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
    Column(modifier = Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BugeyeText("Response body", BugeyeType.titleLarge, modifier = Modifier.weight(1f))
            if (value.text.isNotBlank()) {
                StatusPill(if (isJson) "Valid JSON" else "Not JSON", if (isJson) PillKind.Active else PillKind.Live)
                BugeyeButton("Format", onFormat, style = ButtonStyle.Ghost, size = ButtonSize.Small, enabled = isJson)
            }
            BugeyeButton("Done", onDone, size = ButtonSize.Small)
        }
        VGap.H8()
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

    val colors = BugeyeTheme.colors
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        textStyle = BugeyeType.mono.copy(color = colors.textPrimary),
        visualTransformation = highlight,
        cursorBrush = SolidColor(colors.accentText),
        modifier = modifier
            .clip(RoundedCornerShape(BugeyeRadius.sm))
            .background(colors.subtle)
            .padding(12.dp)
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
internal fun MockEmptyState(title: String, detail: String) {
    EmptyState(Symbol.Rule, title, detail, tone = ToneKind.Amber)
}

internal val MockCard: Color get() = BugeyeTheme.colors.surface
internal val MockEditorSurface: Color get() = BugeyeTheme.colors.surface
internal val MockOnSurface: Color get() = BugeyeTheme.colors.textPrimary
internal val MockOnSurfaceMuted: Color get() = BugeyeTheme.colors.textSecondary
internal val MockAccent: Color get() = BugeyeTheme.colors.accentText
internal val MockSuccess: Color get() = BugeyeTheme.colors.successText
internal val MockError: Color get() = BugeyeTheme.colors.dangerText
