package dev.bugeye.runtime.mocking

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.export.ExportActions
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.CaptionText
import dev.bugeye.runtime.theme.ReadOnlyNotice
import dev.bugeye.runtime.theme.SubtitleText
import dev.bugeye.runtime.theme.TitleText
import dev.bugeye.runtime.theme.VGap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun MockListScreen(onEdit: (String?) -> Unit) {
    val store = BugeyeHub.instance?.mockBook
    if (store == null) {
        MockEmptyState("Bugeye not running", "The controller did not register.")
        return
    }

    val rules by store.rules.collectAsState()
    val readOnlyReason by store.readOnlyReason.collectAsState()
    val transfer = rememberTransfer(store)

    val snackbars = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val onDelete = { id: String ->
        store.delete(id)?.let { deleted ->
            scope.launch {
                snackbars.currentSnackbarData?.dismiss()
                val result = snackbars.showSnackbar(
                    message = "Rule deleted",
                    actionLabel = "Undo",
                    duration = SnackbarDuration.Long,
                )
                if (result == SnackbarResult.ActionPerformed) store.restore(deleted)
            }
        }
        Unit
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TitleText(text = "Mock rules", color = MockOnSurface, modifier = Modifier.weight(1f))
                TextButton(onClick = { onEdit(null) }) {
                    CaptionText(text = "New rule", color = MockAccent)
                }
                TransferMenu(transfer, hasRules = rules.isNotEmpty())
            }
            CaptionText(
                text = "The first enabled rule that matches wins. A match is answered, failed or passed on as the rule says.",
                color = MockOnSurfaceMuted,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            ReadOnlyNotice(readOnlyReason)
            transfer.status?.let { CaptionText(text = it, color = MockOnSurfaceMuted, modifier = Modifier.padding(horizontal = 20.dp)) }
            VGap.H8()

            if (rules.isEmpty()) {
                MockEmptyState(
                    "No mock rules",
                    "Create one here, or open a captured call and tap \"Mock this call\".",
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(rules, key = { it.id }) { rule ->
                        MockRuleRow(
                            rule = rule,
                            onToggle = { store.setEnabled(rule.id, it) },
                            onClick = { onEdit(rule.id) },
                            onDelete = { onDelete(rule.id) },
                        )
                    }
                }
            }
        }
        SnackbarHost(
            hostState = snackbars,
            modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
        ) { data ->
            Snackbar(
                snackbarData = data,
                containerColor = BugeyeTheme.surfaceRaised,
                contentColor = MockOnSurface,
                actionColor = MockAccent,
            )
        }
    }
}

@Composable
private fun MockRuleRow(
    rule: MockRule,
    onToggle: (Boolean) -> Unit,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = MockCard,
    ) {
        Column(modifier = Modifier.clickable(onClick = onClick).padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SubtitleText(
                    text = rule.name.ifBlank { rule.match.url.value },
                    color = MockOnSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Switch(checked = rule.enabled, onCheckedChange = onToggle)
            }
            VGap.H4()
            CaptionText(
                text = buildString {
                    append(rule.match.method ?: "ANY")
                    append("  ·  ${rule.match.url.type.specName}: ${rule.match.url.value}")
                    if (rule.match.query.isNotEmpty()) append("  ·  ${rule.match.query.size} query")
                    if (rule.match.headers.isNotEmpty()) append("  ·  ${rule.match.headers.size} header")
                },
                color = MockOnSurfaceMuted,
            )
            if (rule.cannotMatch) {
                VGap.H4()
                CaptionText(text = "Not matching: invalid or too slow", color = MockError)
            }
            VGap.H4()
            Row(verticalAlignment = Alignment.CenterVertically) {
                CaptionText(
                    text = "${rule.summary}${if (rule.delayMs > 0) "  ·  ${rule.delayMs} ms delay" else ""}",
                    color = if (rule.action is MockRule.Action.Fail) MockError else MockSuccess,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDelete) {
                    CaptionText(text = "Delete", color = MockError)
                }
            }
        }
    }
}

/** Import and export of the rules document: the state behind the "Share" menu of the Mocks screen. */
private class Transfer(
    val exportRules: (masked: Boolean) -> Unit,
    val openFilePicker: () -> Unit,
    val importClipboard: () -> Unit,
    val status: String?,
    val importing: Boolean,
)

@Composable
@Suppress("DEPRECATION")
private fun rememberTransfer(store: MockBook): Transfer {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    var importing by remember { mutableStateOf(false) }
    var summary by remember { mutableStateOf<String?>(null) }

    // Parses off the main thread. A clean import of a few rules is a status line; anything with names
    // to read, skips or new ids is a dialog.
    fun runImport(load: () -> ByteArray) {
        importing = true
        status = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { store.importDocument(load()) } }
            importing = false
            result.onSuccess { done ->
                if (done.skipped == 0 && done.renumbered == 0 && done.added <= 3) status = done.message + "." else summary = done.detail
            }.onFailure { error ->
                status = (error as? MockImportError)?.message ?: MockImportError.Unreadable.message
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runImport {
                val stream = try {
                    context.contentResolver.openInputStream(uri)
                } catch (_: Exception) {
                    null
                } ?: throw MockImportError.UnreadableSource
                MockRulesTransfer.read(stream)
            }
        }
    }

    summary?.let { text ->
        AlertDialog(
            onDismissRequest = { summary = null },
            containerColor = BugeyeTheme.surfaceRaised,
            title = { TitleText(text = "Import mock rules", color = MockOnSurface) },
            text = { CaptionText(text = text, color = MockOnSurfaceMuted, overflow = TextOverflow.Clip) },
            confirmButton = {
                TextButton(onClick = { summary = null }) { CaptionText(text = "OK", color = MockAccent) }
            },
        )
    }

    return Transfer(
        exportRules = { masked ->
            status = null
            scope.launch { status = ExportActions.shareRules(context, store.rules.value, masked) }
        },
        openFilePicker = { picker.launch(arrayOf("*/*")) },
        importClipboard = {
            val text = clipboard.getText()?.text
            if (text.isNullOrEmpty()) {
                status = "The clipboard has no text."
            } else {
                runImport {
                    val bytes = text.toByteArray(Charsets.UTF_8)
                    if (bytes.size > MockRulesTransfer.MAX_IMPORT_BYTES) throw MockImportError.TooLarge
                    bytes
                }
            }
        },
        status = status,
        importing = importing,
    )
}

@Composable
private fun TransferMenu(transfer: Transfer, hasRules: Boolean) {
    var open by remember { mutableStateOf(false) }
    var confirmingSecrets by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { CaptionText(text = "Share", color = MockAccent) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = BugeyeTheme.surfaceRaised) {
            DropdownMenuItem(
                text = { CaptionText(text = "Export (secrets masked)", color = MockOnSurface) },
                enabled = hasRules,
                onClick = {
                    open = false
                    transfer.exportRules(true)
                },
            )
            DropdownMenuItem(
                text = { CaptionText(text = "Export with secrets", color = MockError) },
                enabled = hasRules,
                onClick = {
                    open = false
                    confirmingSecrets = true
                },
            )
            DropdownMenuItem(
                text = { CaptionText(text = "Import from file", color = MockOnSurface) },
                enabled = !transfer.importing,
                onClick = {
                    open = false
                    transfer.openFilePicker()
                },
            )
            DropdownMenuItem(
                text = { CaptionText(text = "Paste from clipboard", color = MockOnSurface) },
                enabled = !transfer.importing,
                onClick = {
                    open = false
                    transfer.importClipboard()
                },
            )
        }
    }
    if (confirmingSecrets) {
        AlertDialog(
            onDismissRequest = { confirmingSecrets = false },
            containerColor = BugeyeTheme.surfaceRaised,
            title = { TitleText(text = "Export with secrets", color = MockOnSurface) },
            text = {
                CaptionText(
                    text = "Tokens and passwords in the rules are NOT hidden in this file. Share it only with people who may see them.",
                    color = MockOnSurfaceMuted,
                    overflow = TextOverflow.Clip,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmingSecrets = false
                    transfer.exportRules(false)
                }) { CaptionText(text = "Export", color = MockError) }
            },
            dismissButton = {
                TextButton(onClick = { confirmingSecrets = false }) { CaptionText(text = "Cancel", color = MockOnSurfaceMuted) }
            },
        )
    }
}
