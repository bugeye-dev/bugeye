package dev.bugeye.runtime.bridge

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.theme.BugeyeButton
import dev.bugeye.runtime.theme.BugeyeConfirmDialog
import dev.bugeye.runtime.theme.BugeyeDialog
import dev.bugeye.runtime.theme.BugeyeSwitch
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.ButtonSize
import dev.bugeye.runtime.theme.ButtonStyle
import dev.bugeye.runtime.theme.CopyButton
import dev.bugeye.runtime.theme.EmptyState
import dev.bugeye.runtime.theme.InfoCard
import dev.bugeye.runtime.theme.InfoRow
import dev.bugeye.runtime.theme.ListCard
import dev.bugeye.runtime.theme.ListRow
import dev.bugeye.runtime.theme.PillKind
import dev.bugeye.runtime.theme.SectionHeader
import dev.bugeye.runtime.theme.StatusPill
import dev.bugeye.runtime.theme.Symbol
import dev.bugeye.runtime.theme.ToneKind
import dev.bugeye.runtime.theme.rememberCopier
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** True while an agent has called in the last half minute. */
@Composable
internal fun rememberAiConnected(bridge: BridgeController?): Boolean {
    if (bridge == null) return false
    val touched by bridge.clients.changes.collectAsState()
    val connected by produceState(false, bridge, touched) {
        while (true) {
            value = bridge.clients.active().isNotEmpty()
            delay(POLL_MS)
        }
    }
    return connected
}

private const val POLL_MS = 2_000L

/** The "AI connected" chip; nothing shows when no agent is connected. */
@Composable
internal fun AiConnectedChip(modifier: Modifier = Modifier) {
    if (rememberAiConnected(BugeyeHub.instance?.bridge)) StatusPill("AI connected", PillKind.Active, modifier)
}

/** The first write of an agent waits here for a yes from the person holding the device. */
@Composable
internal fun BridgeApprovalPrompt() {
    val approval = BugeyeHub.instance?.bridge?.approval ?: return
    val client by approval.pending.collectAsState()
    val asking = client ?: return
    BugeyeDialog(
        title = "Allow $asking to change mock rules and flags?",
        confirmLabel = "Allow",
        dismissLabel = "Don't allow",
        onConfirm = approval::approve,
        onDismiss = approval::deny,
    ) {
        BugeyeText(
            "It can switch flags and add, turn on or off, and delete mock rules. Nothing else. " +
                "You can undo it all under Settings, AI bridge.",
            BugeyeType.body,
            color = BugeyeTheme.colors.textSecondary,
            overflow = TextOverflow.Visible,
        )
    }
}

@Composable
internal fun SettingsScreen() {
    val bridge = BugeyeHub.instance?.bridge
    if (bridge == null) {
        EmptyState(Symbol.Error, "Bugeye not running", "The controller did not register.", tone = ToneKind.Danger)
        return
    }
    val enabled by bridge.enabled.collectAsState()
    val port by bridge.port.collectAsState()
    val token by bridge.tokenText.collectAsState()
    val entries by bridge.audit.entries.collectAsState()
    val scope = rememberCoroutineScope()
    SettingsContent(
        enabled = enabled,
        port = port,
        token = token,
        connected = rememberAiConnected(bridge),
        changes = entries,
        onEnabled = bridge::setEnabled,
        onRegenerate = bridge::regenerateToken,
        onRevertAll = { scope.launch { withContext(Dispatchers.IO) { bridge.revertAll() } } },
    )
}

/** Everything the screen shows is passed in, so it can be drawn without a running bridge. */
@Composable
internal fun SettingsContent(
    enabled: Boolean,
    port: Int?,
    token: String?,
    connected: Boolean,
    changes: List<AuditEntry>,
    onEnabled: (Boolean) -> Unit,
    onRegenerate: () -> Unit,
    onRevertAll: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ListCard {
            ListRow(
                title = "AI bridge",
                subtitle = "Lets an AI agent on your computer read this app and make a few safe changes.",
                subtitleMaxLines = 3,
                chevron = false,
                divider = false,
                trailing = { BugeyeSwitch(checked = enabled, onCheckedChange = onEnabled) },
            )
        }
        if (enabled) {
            Connection(port, token, connected, onRegenerate)
        }
        // Switching the bridge off must not hide what an agent changed.
        if (enabled || changes.isNotEmpty()) AiChanges(changes, onRevertAll)
    }
}

@Composable
private fun Connection(port: Int?, token: String?, connected: Boolean, onRegenerate: () -> Unit) {
    val copier = rememberCopier()
    var askRegenerate by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) { SectionHeader("Connection") }
            if (connected) StatusPill("AI connected", PillKind.Active)
        }
        InfoCard {
            if (port == null) {
                InfoRow("Port", "None free between 47831 and 47840.", divider = false)
            } else {
                InfoRow("Listening", "127.0.0.1:$port", mono = true, copyable = true)
                InfoRow("From a computer", "adb forward tcp:$port tcp:$port", mono = true, copyable = true)
                InfoRow("Token", token?.let { "••••••••${it.takeLast(4)}" } ?: "…", mono = true, divider = false)
            }
        }
        if (port != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CopyButton(copied = copier.copied == TOKEN_KEY, label = "Copy token") {
                    token?.let { copier(TOKEN_KEY, it) }
                }
                BugeyeButton(
                    "Regenerate",
                    onClick = { askRegenerate = true },
                    style = ButtonStyle.Ghost,
                    size = ButtonSize.Small,
                )
            }
        }
    }
    if (askRegenerate) {
        BugeyeConfirmDialog(
            title = "Make a new token?",
            message = "Agents using the old token lose access, and the approval to make changes ends.",
            confirmLabel = "Regenerate",
            onConfirm = {
                askRegenerate = false
                onRegenerate()
            },
            onDismiss = { askRegenerate = false },
        )
    }
}

private const val TOKEN_KEY = "token"

@Composable
private fun AiChanges(entries: List<AuditEntry>, onRevertAll: () -> Unit) {
    var askRevert by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader(
            "AI changes",
            trailing = {
                BugeyeButton(
                    "Revert all",
                    onClick = { askRevert = true },
                    style = ButtonStyle.Ghost,
                    size = ButtonSize.Small,
                    enabled = entries.any { !it.reverted },
                )
            },
        )
        if (entries.isEmpty()) {
            BugeyeText("Nothing changed yet.", BugeyeType.supporting, color = BugeyeTheme.colors.textSecondary)
        } else {
            val time = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
            ListCard {
                entries.forEachIndexed { index, entry ->
                    ListRow(
                        title = entry.detail,
                        subtitle = "${entry.client}, ${time.format(Date(entry.timestamp))}",
                        chevron = false,
                        divider = index < entries.lastIndex,
                        trailing = {
                            if (entry.reverted) {
                                BugeyeText("Reverted", BugeyeType.supporting, color = BugeyeTheme.colors.textSecondary)
                            }
                        },
                    )
                }
            }
        }
    }
    if (askRevert) {
        BugeyeConfirmDialog(
            title = "Revert all AI changes?",
            message = "Flags go back to how they were, and rules the agent added, changed or deleted are put back.",
            confirmLabel = "Revert all",
            onConfirm = {
                askRevert = false
                onRevertAll()
            },
            onDismiss = { askRevert = false },
        )
    }
}
