package dev.bugeye.runtime.storage

import android.content.SharedPreferences
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.core.counted
import dev.bugeye.runtime.json.JsonFormatter
import dev.bugeye.runtime.json.JsonText
import dev.bugeye.runtime.theme.BugeyeButton
import dev.bugeye.runtime.theme.BugeyeConfirmDialog
import dev.bugeye.runtime.theme.BugeyeDialog
import dev.bugeye.runtime.theme.BugeyeField
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.ButtonSize
import dev.bugeye.runtime.theme.ButtonStyle
import dev.bugeye.runtime.theme.Divider
import dev.bugeye.runtime.theme.EmptyState
import dev.bugeye.runtime.theme.Link
import dev.bugeye.runtime.theme.ListCard
import dev.bugeye.runtime.theme.ListRow
import dev.bugeye.runtime.theme.SearchField
import dev.bugeye.runtime.theme.Symbol
import dev.bugeye.runtime.theme.Tag
import dev.bugeye.runtime.theme.VGap
import dev.bugeye.runtime.theme.tnum
import kotlinx.coroutines.flow.MutableStateFlow

@Composable
internal fun PrefsEditorScreen() {
    val source by (BugeyeHub.instance?.prefsSource ?: MutableStateFlow(null)).collectAsState()
    val current = source
    if (current == null) {
        EmptyState(Symbol.Storage, "No preferences", "The app's SharedPreferences could not be read.")
        return
    }
    PrefsEditorContent(current)
}

@Composable
private fun PrefsEditorContent(source: PrefsSource) {
    val viewModel = viewModel(key = source.toString()) { PrefsEditorViewModel(source) }
    val state by viewModel.state.collectAsState()
    val dispatch = viewModel::dispatch
    val colors = BugeyeTheme.colors

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BugeyeText(
                "${state.filtered.size} of ${counted(state.entries.size, "entry", "entries")} · live",
                BugeyeType.supporting.tnum,
                color = colors.textSecondary,
                modifier = Modifier.weight(1f),
            )
            BugeyeButton(
                "Clear all",
                onClick = { dispatch(PrefsEditorIntent.RequestClearAll) },
                style = ButtonStyle.Ghost,
                size = ButtonSize.Small,
                leading = Symbol.Delete,
                enabled = state.entries.isNotEmpty(),
                destructive = true,
            )
        }
        SearchField(
            value = state.query,
            onValueChange = { dispatch(PrefsEditorIntent.Search(it)) },
            placeholder = "Search key",
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        )

        val (system, app) = state.filtered.partition { it.isSystem }
        var systemOpen by rememberSaveable { mutableStateOf(false) }
        val showSystem = systemOpen || state.query.isNotBlank()
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (app.isNotEmpty()) {
                item(key = "app") {
                    PrefGroup(app, state.revealedKeys, dispatch)
                }
            }
            if (system.isNotEmpty()) {
                item(key = "system_toggle") {
                    Link(
                        text = "System (${system.size}) · ${if (showSystem) "hide" else "show"}",
                        onClick = { systemOpen = !systemOpen },
                    )
                }
                if (showSystem) {
                    item(key = "system") { PrefGroup(system, state.revealedKeys, dispatch) }
                }
            }
            if (state.filtered.isEmpty()) {
                item {
                    EmptyState(
                        Symbol.Storage,
                        if (state.entries.isEmpty()) "No stored values" else "No key matches",
                        if (state.entries.isEmpty()) "Nothing has been saved yet." else "Try a shorter search.",
                    )
                }
            }
        }
    }

    state.editing?.let { EditDialog(it, dispatch) }

    if (state.confirmingClearAll) {
        BugeyeConfirmDialog(
            title = "Clear all stored values?",
            message = "Deletes all ${counted(
                state.entries.size,
                "entry",
                "entries",
            )}, including any tokens or session data. There is no undo.",
            confirmLabel = "Clear all",
            onConfirm = { dispatch(PrefsEditorIntent.ConfirmClearAll) },
            onDismiss = { dispatch(PrefsEditorIntent.CancelClearAll) },
        )
    }
}

@Composable
private fun PrefGroup(entries: List<PrefEntry>, revealedKeys: Set<String>, dispatch: (PrefsEditorIntent) -> Unit) {
    ListCard {
        entries.forEachIndexed { index, entry ->
            PrefRow(entry, entry.key in revealedKeys, dispatch, divider = index < entries.lastIndex)
        }
    }
}

/** Tap a row to reveal or expand it; Edit and Delete show once it is open. */
@Composable
private fun PrefRow(entry: PrefEntry, revealed: Boolean, dispatch: (PrefsEditorIntent) -> Unit, divider: Boolean) {
    val colors = BugeyeTheme.colors
    val masked = entry.isSecret && !revealed
    Column(modifier = Modifier.animateContentSize()) {
        ListRow(
            title = entry.key,
            subtitle = if (masked) "•••••••• (tap to reveal)" else entry.text.ifEmpty { "\"\"" },
            trailing = { Tag(entry.type.label, colors.tagNeutral) },
            chevron = false,
            divider = divider && !revealed,
            onClick = { dispatch(PrefsEditorIntent.ToggleReveal(entry.key)) },
        )
        if (revealed) {
            if (entry.type == PrefType.STRING && JsonFormatter.looksLikeJson(entry.text)) {
                JsonText(entry.text, Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp))
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (entry.type != PrefType.UNSUPPORTED) {
                    BugeyeButton("Edit", {
                        dispatch(PrefsEditorIntent.StartEdit(entry))
                    }, style = ButtonStyle.Ghost, size = ButtonSize.Small, leading = Symbol.Edit)
                }
                BugeyeButton("Delete", {
                    dispatch(PrefsEditorIntent.Delete(entry.key))
                }, style = ButtonStyle.Ghost, size = ButtonSize.Small, leading = Symbol.Delete, destructive = true)
            }
            if (divider) Divider(modifier = Modifier.padding(start = 12.dp))
        }
    }
}

@Composable
private fun EditDialog(editing: PrefEditing, dispatch: (PrefsEditorIntent) -> Unit) {
    val type = editing.entry.type
    BugeyeDialog(
        title = editing.entry.key,
        confirmLabel = "Save",
        onConfirm = { dispatch(PrefsEditorIntent.SaveEdit) },
        onDismiss = { dispatch(PrefsEditorIntent.CancelEdit) },
    ) {
        BugeyeField(
            value = editing.input,
            onValueChange = { dispatch(PrefsEditorIntent.EditInput(it)) },
            label = when (type) {
                PrefType.BOOLEAN -> "Boolean: true or false"
                PrefType.STRING_SET -> "String set: one item per line"
                else -> type.label
            },
            placeholder = type.label,
            singleLine = type != PrefType.STRING && type != PrefType.STRING_SET,
            minLines = if (type == PrefType.STRING || type == PrefType.STRING_SET) 3 else 1,
            mono = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = when (type) {
                    PrefType.INT, PrefType.LONG -> KeyboardType.Number
                    PrefType.FLOAT, PrefType.DOUBLE -> KeyboardType.Decimal
                    else -> KeyboardType.Text
                },
            ),
        )
        editing.error?.let {
            VGap.H8()
            BugeyeText(
                it,
                BugeyeType.supporting,
                color = BugeyeTheme.colors.dangerText,
                overflow = TextOverflow.Visible,
            )
        }
    }
}
