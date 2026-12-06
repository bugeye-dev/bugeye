package dev.bugeye.runtime.mocking

import android.widget.Button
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.bugeye.Bugeye
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.export.ExportActions
import dev.bugeye.runtime.theme.BugeyeButton
import dev.bugeye.runtime.theme.BugeyeConfirmDialog
import dev.bugeye.runtime.theme.BugeyeDialog
import dev.bugeye.runtime.theme.BugeyeRadius
import dev.bugeye.runtime.theme.BugeyeSwitch
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.ButtonSize
import dev.bugeye.runtime.theme.EmptyState
import dev.bugeye.runtime.theme.Icon
import dev.bugeye.runtime.theme.IconTile
import dev.bugeye.runtime.theme.ListCard
import dev.bugeye.runtime.theme.ListRow
import dev.bugeye.runtime.theme.MenuItem
import dev.bugeye.runtime.theme.OverflowMenu
import dev.bugeye.runtime.theme.ReadOnlyNotice
import dev.bugeye.runtime.theme.Symbol
import dev.bugeye.runtime.theme.ToneKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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

    val colors = BugeyeTheme.colors
    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BugeyeText(
                    "The first enabled rule that matches wins.",
                    BugeyeType.supporting,
                    color = MockOnSurfaceMuted,
                    modifier = Modifier.weight(1f),
                )
                BugeyeButton("New rule", onClick = { onEdit(null) }, size = ButtonSize.Small, leading = Symbol.Add)
                TransferMenu(transfer, hasRules = rules.isNotEmpty())
            }
            ReadOnlyNotice(readOnlyReason)
            transfer.status?.let {
                BugeyeText(it, BugeyeType.supporting, color = MockOnSurfaceMuted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            }

            if (rules.isEmpty()) {
                EmptyState(
                    Symbol.Rule,
                    "No mock rules",
                    "Create one here, or open a captured call and tap \"Mock this call\".",
                    tone = ToneKind.Amber,
                    action = { BugeyeButton("New rule", onClick = { onEdit(null) }, leading = Symbol.Add) },
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 24.dp),
                ) {
                    item {
                        ListCard {
                            rules.forEachIndexed { index, rule ->
                                MockRuleRow(
                                    rule = rule,
                                    divider = index < rules.lastIndex,
                                    onToggle = { store.setEnabled(rule.id, it) },
                                    onClick = { onEdit(rule.id) },
                                    onDelete = { onDelete(rule.id) },
                                )
                            }
                        }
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
                shape = RoundedCornerShape(BugeyeRadius.md),
                containerColor = colors.selection.fill,
                contentColor = colors.selection.on,
                actionColor = colors.selection.on,
            )
        }
    }
}

@Composable
private fun MockRuleRow(
    rule: MockRule,
    divider: Boolean,
    onToggle: (Boolean) -> Unit,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = BugeyeTheme.colors
    Box(modifier = Modifier.alpha(if (rule.enabled) 1f else 0.5f)) {
        ListRow(
            title = rule.name.ifBlank { rule.match.url.value },
            subtitle = buildString {
                if (rule.cannotMatch) append("Not matching: invalid or too slow · ")
                append(rule.match.method ?: "ANY")
                append(" · ${rule.match.url.type.specName}: ${rule.match.url.value}")
                if (rule.match.query.isNotEmpty()) append(" · ${rule.match.query.size} query")
                if (rule.match.headers.isNotEmpty()) append(" · ${rule.match.headers.size} header")
                append(" · ${rule.summary}")
                if (rule.delayMs > 0) append(" · ${rule.delayMs} ms delay")
            },
            subtitleMaxLines = 2,
            leading = {
                IconTile(
                    Symbol.Rule,
                    if (rule.cannotMatch || rule.action is MockRule.Action.Fail) ToneKind.Danger else ToneKind.Amber,
                )
            },
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BugeyeSwitch(checked = rule.enabled, onCheckedChange = onToggle)
                    Box(
                        modifier = Modifier.size(40.dp).clickable(role = Role.Button, onClick = onDelete)
                            .semantics { contentDescription = "Delete rule" },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Symbol.Delete, colors.textTertiary, size = 18.dp) }
                }
            },
            chevron = false,
            divider = divider,
            onClick = onClick,
        )
    }
}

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

    fun runImport(load: () -> ByteArray) {
        importing = true
        status = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { store.importDocument(load()) } }
            importing = false
            result.onSuccess { done ->
                if (done.needsDialog) summary = done.detail else status = done.message + "."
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
        BugeyeDialog(
            title = "Import mock rules",
            confirmLabel = "OK",
            dismissLabel = "Close",
            onConfirm = { summary = null },
            onDismiss = { summary = null },
        ) {
            BugeyeText(text, BugeyeType.body, color = MockOnSurfaceMuted, overflow = TextOverflow.Visible)
        }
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
    var confirmingSecrets by remember { mutableStateOf(false) }
    OverflowMenu(
        items = listOf(
            MenuItem("Export (secrets masked)", { transfer.exportRules(true) }, Symbol.Upload, enabled = hasRules),
            MenuItem("Export with secrets", { confirmingSecrets = true }, Symbol.Upload, destructive = true, enabled = hasRules),
            MenuItem("Import from file", transfer.openFilePicker, Symbol.Download, enabled = !transfer.importing),
            MenuItem("Paste from clipboard", transfer.importClipboard, Symbol.ContentCopy, enabled = !transfer.importing),
        ),
        symbol = Symbol.IosShare,
        description = "Share or import rules",
    )
    if (confirmingSecrets) {
        BugeyeConfirmDialog(
            title = "Export with secrets",
            message = "Tokens and passwords in the rules are NOT hidden in this file. Share it only with people who may see them.",
            confirmLabel = "Export",
            onConfirm = {
                confirmingSecrets = false
                transfer.exportRules(false)
            },
            onDismiss = { confirmingSecrets = false },
        )
    }
}
