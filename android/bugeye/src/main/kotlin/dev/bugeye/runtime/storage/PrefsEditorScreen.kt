package dev.bugeye.runtime.storage

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.core.counted
import dev.bugeye.runtime.storage.PrefsSource
import dev.bugeye.runtime.theme.BugeyeConfirmDialog
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.CaptionText
import dev.bugeye.runtime.theme.EmptyPane
import dev.bugeye.runtime.theme.HGap
import dev.bugeye.runtime.theme.MicroText
import dev.bugeye.runtime.theme.SearchBarShape
import dev.bugeye.runtime.theme.SubtitleText
import dev.bugeye.runtime.theme.TitleText
import dev.bugeye.runtime.theme.VGap
import kotlinx.coroutines.flow.MutableStateFlow

@Composable
internal fun PrefsEditorScreen() {
    val source by (BugeyeHub.instance?.prefsSource ?: MutableStateFlow(null)).collectAsState()
    val current = source
    if (current == null) {
        EmptyPane(
            title = "No preferences",
            detail = "The app's SharedPreferences could not be read.",
        )
        return
    }
    PrefsEditorContent(current)
}

@Composable
private fun PrefsEditorContent(source: PrefsSource) {
    val viewModel = viewModel(key = source.toString()) { PrefsEditorViewModel(source) }
    val state by viewModel.state.collectAsState()
    val dispatch = viewModel::dispatch

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                CaptionText(
                    text = "${state.filtered.size} of ${counted(state.entries.size, "entry", "entries")} · live",
                    color = DsOnSurfaceMuted,
                )
            }
            TextButton(
                onClick = { dispatch(PrefsEditorIntent.RequestClearAll) },
                enabled = state.entries.isNotEmpty(),
            ) {
                CaptionText(text = "Clear all", color = DsDanger)
            }
        }

        DsTextField(
            value = state.query,
            onValueChange = { dispatch(PrefsEditorIntent.Search(it)) },
            placeholder = "Search key",
            singleLine = true,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )

        val (system, app) = state.filtered.partition { it.isSystem }
        var systemOpen by rememberSaveable { mutableStateOf(false) }
        val showSystem = systemOpen || state.query.isNotBlank()
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(app, key = { it.key }) { entry ->
                PrefRow(
                    entry = entry,
                    revealed = entry.key in state.revealedKeys,
                    dispatch = dispatch,
                )
                VGap.H8()
            }
            if (system.isNotEmpty()) {
                item {
                    CaptionText(
                        text = "System (${system.size}) · ${if (showSystem) "hide" else "show"}",
                        color = DsAccent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { systemOpen = !systemOpen }
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                    )
                }
                if (showSystem) {
                    items(system, key = { it.key }) { entry ->
                        PrefRow(
                            entry = entry,
                            revealed = entry.key in state.revealedKeys,
                            dispatch = dispatch,
                        )
                        VGap.H8()
                    }
                }
            }
            if (state.filtered.isEmpty()) {
                item {
                    CaptionText(
                        text = if (state.entries.isEmpty()) "No stored values" else "No key matches",
                        color = DsOnSurfaceMuted,
                        modifier = Modifier.padding(20.dp),
                    )
                }
            }
            item { VGap.H24() }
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
private fun PrefRow(entry: PrefEntry, revealed: Boolean, dispatch: (PrefsEditorIntent) -> Unit) {
    val masked = entry.isSecret && !revealed
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = RoundedCornerShape(12.dp),
        color = DsCard,
    ) {
        Column(modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SubtitleText(text = entry.key, color = DsOnSurface, modifier = Modifier.weight(1f))
                HGap.W8()
                MicroText(text = entry.type.label, color = DsAccent, modifier = Modifier.padding(end = 10.dp))
            }
            VGap.H4()
            CaptionText(
                text = if (masked) "•••••••• (tap to reveal)" else entry.text.ifEmpty { "\"\"" },
                color = if (masked) DsOnSurfaceMuted else DsValue,
                maxLines = if (revealed) Int.MAX_VALUE else 4,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { dispatch(PrefsEditorIntent.ToggleReveal(entry.key)) }
                    .padding(end = 10.dp),
            )
            Row {
                if (entry.type != PrefType.UNSUPPORTED) {
                    TextButton(onClick = { dispatch(PrefsEditorIntent.StartEdit(entry)) }) {
                        CaptionText(text = "Edit", color = DsAccent)
                    }
                }
                TextButton(onClick = { dispatch(PrefsEditorIntent.Delete(entry.key)) }) {
                    CaptionText(text = "Delete", color = DsDanger)
                }
            }
        }
    }
}

@Composable
private fun EditDialog(editing: PrefEditing, dispatch: (PrefsEditorIntent) -> Unit) {
    val type = editing.entry.type
    AlertDialog(
        onDismissRequest = { dispatch(PrefsEditorIntent.CancelEdit) },
        containerColor = DsCard,
        title = { TitleText(text = editing.entry.key, color = DsOnSurface) },
        text = {
            Column {
                CaptionText(
                    text = when (type) {
                        PrefType.BOOLEAN -> "Boolean — true or false"
                        PrefType.STRING_SET -> "String set — one item per line"
                        else -> type.label
                    },
                    color = DsOnSurfaceMuted,
                )
                VGap.H8()
                DsTextField(
                    value = editing.input,
                    onValueChange = { dispatch(PrefsEditorIntent.EditInput(it)) },
                    placeholder = type.label,
                    singleLine = type != PrefType.STRING && type != PrefType.STRING_SET,
                    keyboardType = when (type) {
                        PrefType.INT, PrefType.LONG -> KeyboardType.Number
                        PrefType.FLOAT, PrefType.DOUBLE -> KeyboardType.Decimal
                        else -> KeyboardType.Text
                    },
                )
                editing.error?.let {
                    VGap.H4()
                    CaptionText(text = it, color = DsDanger)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { dispatch(PrefsEditorIntent.SaveEdit) }) {
                CaptionText(text = "Save", color = DsAccent)
            }
        },
        dismissButton = {
            TextButton(onClick = { dispatch(PrefsEditorIntent.CancelEdit) }) {
                CaptionText(text = "Cancel", color = DsOnSurfaceMuted)
            }
        },
    )
}

@Composable
private fun DsTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    singleLine: Boolean,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = singleLine,
        maxLines = if (singleLine) 1 else 8,
        shape = SearchBarShape,
        placeholder = { CaptionText(text = placeholder, color = DsOnSurfaceMuted) },
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = DsOnSurface,
            unfocusedTextColor = DsOnSurface,
            cursorColor = BugeyeTheme.colors.accentText,
            focusedBorderColor = BugeyeTheme.colors.accentText,
            unfocusedBorderColor = BugeyeTheme.colors.border,
        ),
        modifier = modifier.fillMaxWidth(),
    )
}

private val DsCard: Color get() = BugeyeTheme.colors.surface
private val DsOnSurface: Color get() = BugeyeTheme.colors.textPrimary
private val DsOnSurfaceMuted: Color get() = BugeyeTheme.colors.textSecondary
private val DsValue: Color get() = BugeyeTheme.colors.textPrimary
private val DsAccent: Color get() = BugeyeTheme.colors.accentText
private val DsDanger: Color get() = BugeyeTheme.colors.dangerText
