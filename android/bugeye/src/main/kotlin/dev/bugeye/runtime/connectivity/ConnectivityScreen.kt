package dev.bugeye.runtime.connectivity

import android.content.Intent
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.core.counted
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.CaptionText
import dev.bugeye.runtime.theme.KeyValueRow
import dev.bugeye.runtime.theme.LabelText
import dev.bugeye.runtime.theme.PillTabRow
import dev.bugeye.runtime.theme.RaisedCard
import dev.bugeye.runtime.theme.SearchBarShape
import dev.bugeye.runtime.theme.SubtitleText
import dev.bugeye.runtime.theme.VGap
import dev.bugeye.runtime.theme.searchFieldColors

private val ATTEMPT_CHOICES = listOf(5, 10, 20)

/** Probes run only after a tap, and stop when the screen or the app leaves the foreground. */
@Composable
internal fun ConnectivityScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hosts = remember { BugeyeHub.instance?.config?.probeHosts.orEmpty() }
    val runner = remember { ProbeRunner(AndroidDialer(), scope) }
    val watcher = remember { NetworkWatcher(context) }
    val state by runner.state.collectAsState()
    val network by watcher.snapshot.collectAsState()

    var target by rememberSaveable { mutableStateOf(hosts.firstOrNull().orEmpty()) }
    var attemptChoice by rememberSaveable { mutableStateOf(1) }

    val owner = LocalContext.current as? LifecycleOwner
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> watcher.start()

                Lifecycle.Event.ON_STOP -> {
                    watcher.stop()
                    runner.cancel()
                }

                else -> Unit
            }
        }
        owner?.lifecycle?.addObserver(observer)
        if (owner?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == true) watcher.start()
        onDispose {
            owner?.lifecycle?.removeObserver(observer)
            watcher.stop()
            runner.cancel()
        }
    }

    val environment = remember(network) { listOf(deviceLine()) + network.reportLines() }

    ConnectivityContent(
        state = state,
        network = network,
        hosts = hosts,
        target = target,
        onTargetChange = { target = it },
        attemptChoice = attemptChoice,
        onAttemptChoice = { attemptChoice = it },
        environment = environment,
        onRun = { host -> runner.start(host, ATTEMPT_CHOICES[attemptChoice]) },
        onCancel = runner::cancel,
    )
}

/** Stateless, so a test can draw any state of the screen. */
@Composable
internal fun ConnectivityContent(
    state: ProbeState,
    network: NetworkSnapshot,
    hosts: List<String>,
    target: String,
    onTargetChange: (String) -> Unit,
    attemptChoice: Int,
    onAttemptChoice: (Int) -> Unit,
    environment: List<String>,
    onRun: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val host = ProbeTarget.hostFrom(target)
    val finished = state.attempts.isNotEmpty() && !state.running
    // Results belong to the host that was run; once the field moves on they are dimmed, not trusted.
    val stale = state.attempts.isNotEmpty() && !state.running && state.host != host

    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp, vertical = 8.dp),
        ) {
            item {
                CaptionText(
                    text = "Test the connection to a host from this device, on this network",
                    color = BugeyeTheme.colors.textSecondary,
                )
                VGap.H16()
                NetworkCard(network)
                VGap.H16()
                TargetField(target, hosts, enabled = !state.running, onChange = onTargetChange)
                val typed = target.trim()
                if (host == null || host != typed) {
                    CaptionText(
                        text = host ?: "Enter a host such as example.com",
                        color = if (host == null) BugeyeTheme.colors.dangerText else BugeyeTheme.colors.textSecondary,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                PillTabRow(
                    tabs = ATTEMPT_CHOICES.map { "$it per test" },
                    selectedIndex = attemptChoice,
                    horizontalPadding = 0.dp,
                    onSelect = { if (!state.running) onAttemptChoice(it) },
                )
                if (stale) {
                    CaptionText(
                        text = "These results are for ${state.host}. Run again for ${host ?: "the new host"}.",
                        color = BugeyeTheme.colors.warningText,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                VGap.H12()
                Column(modifier = Modifier.alpha(if (stale) STALE_ALPHA else 1f)) {
                    if (state.attempts.isNotEmpty()) SummaryCard(state)
                }
                if (state.attempts.isEmpty() && !state.running) {
                    CaptionText(
                        text = "Run a test to see how this device reaches the host.",
                        color = BugeyeTheme.colors.textSecondary,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
            if (state.attempts.isNotEmpty()) {
                item {
                    VGap.H16()
                    SubtitleText(
                        text = "Attempts",
                        color = BugeyeTheme.colors.textPrimary,
                        modifier = Modifier.alpha(if (stale) STALE_ALPHA else 1f),
                    )
                    VGap.H8()
                }
                items(ProbeReport.items(state.attempts), key = { it.key }) { item ->
                    Column(modifier = Modifier.alpha(if (stale) STALE_ALPHA else 1f)) {
                        when (item) {
                            is AttemptItem.Single -> AttemptRow(item.attempt)
                            is AttemptItem.FailureGroup -> FailureGroupRow(item)
                        }
                    }
                }
            }
        }
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
            CaptionText(
                text = if (stale) "Last run: ${state.host}, ${state.status}" else state.status,
                color = BugeyeTheme.colors.textSecondary,
            )
            Controls(
                running = state.running,
                canRun = host != null,
                canShare = finished,
                onRun = { host?.let(onRun) },
                onCancel = onCancel,
                reportText = { ProbeReport.text(state, environment) },
            )
        }
    }
}

private const val STALE_ALPHA = 0.4f

@Composable
private fun NetworkCard(network: NetworkSnapshot) {
    RaisedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            network.rows().forEach { (key, value) -> KeyValueRow(key, value) }
        }
    }
}

@Composable
private fun TargetField(value: String, hosts: List<String>, enabled: Boolean, onChange: (String) -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            enabled = enabled,
            singleLine = true,
            shape = SearchBarShape,
            placeholder = { CaptionText(text = "Paste a URL or a host", color = BugeyeTheme.colors.textSecondary) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            colors = searchFieldColors(),
            modifier = Modifier.weight(1f),
        )
        if (hosts.isNotEmpty()) {
            TextButton(onClick = { menuOpen = true }, enabled = enabled) {
                CaptionText(text = "Hosts", color = BugeyeTheme.colors.accentText)
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                hosts.forEach { item ->
                    DropdownMenuItem(
                        text = { CaptionText(text = item, color = BugeyeTheme.colors.textPrimary) },
                        onClick = {
                            menuOpen = false
                            onChange(item)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun Controls(
    running: Boolean,
    canRun: Boolean,
    canShare: Boolean,
    onRun: () -> Unit,
    onCancel: () -> Unit,
    reportText: () -> String,
) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (running) {
            Button(
                onClick = onCancel,
                colors = ButtonDefaults.buttonColors(containerColor = BugeyeTheme.colors.dangerText),
            ) { LabelText(text = "Cancel", color = BugeyeTheme.colors.textPrimary) }
        } else {
            Button(
                onClick = onRun,
                enabled = canRun,
                colors = ButtonDefaults.buttonColors(containerColor = BugeyeTheme.colors.accentText),
            ) { LabelText(text = "Run", color = BugeyeTheme.colors.onAccent) }
        }
        TextButton(onClick = { clipboard.setText(AnnotatedString(reportText())) }, enabled = canShare) {
            CaptionText(
                text = "Copy",
                color = if (canShare) BugeyeTheme.colors.accentText else BugeyeTheme.colors.textSecondary,
            )
        }
        TextButton(
            onClick = {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, reportText())
                context.startActivity(Intent.createChooser(send, null))
            },
            enabled = canShare,
        ) {
            CaptionText(
                text = "Share",
                color = if (canShare) BugeyeTheme.colors.accentText else BugeyeTheme.colors.textSecondary,
            )
        }
    }
}

@Composable
private fun SummaryCard(state: ProbeState) {
    RaisedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            SubtitleText(text = "Summary", color = BugeyeTheme.colors.textPrimary)
            VGap.H8()
            CaptionText(
                text = "Resolved ${counted(state.resolvedIps.size, "address", "addresses")}",
                color = BugeyeTheme.colors.textSecondary,
            )
            VGap.H8()
            ProbeReport.tallyByKind(state.attempts).forEach { TallyRow(it.label, it) }
            val rows = ProbeReport.byAddress(state.attempts)
            if (rows.size > 1 || rows.any { !it.default.allGood || !it.tls12.allGood }) {
                VGap.H12()
                CaptionText(
                    text = "Direct to each address: default TLS, then TLS 1.2",
                    color = BugeyeTheme.colors.textSecondary,
                )
                VGap.H4()
                rows.forEach { row ->
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        CaptionText(
                            text = row.address,
                            color = BugeyeTheme.colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        CaptionText(text = row.default.text, color = tallyColor(row.default))
                        CaptionText(text = "  ", color = BugeyeTheme.colors.textPrimary)
                        CaptionText(text = row.tls12.text, color = tallyColor(row.tls12))
                    }
                }
            }
        }
    }
}

@Composable
private fun TallyRow(label: String, tally: Tally) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        CaptionText(text = label, color = BugeyeTheme.colors.textPrimary, modifier = Modifier.weight(1f))
        CaptionText(text = tally.text, color = tallyColor(tally))
    }
}

private fun tallyColor(tally: Tally): Color = when {
    tally.allGood -> BugeyeTheme.colors.successText
    tally.ok == 0 -> BugeyeTheme.colors.dangerText
    else -> BugeyeTheme.colors.warningText
}

@Composable
private fun FailureGroupRow(group: AttemptItem.FailureGroup) {
    var open by remember(group.key) { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CaptionText(text = group.title, color = BugeyeTheme.colors.dangerText, modifier = Modifier.weight(1f))
            CaptionText(text = if (open) "Hide" else "Show", color = BugeyeTheme.colors.accentText)
        }
        if (open) {
            Column(modifier = Modifier.padding(start = 12.dp)) {
                group.attempts.forEach { AttemptRow(it, showError = false) }
            }
        }
    }
}

@Composable
private fun AttemptRow(attempt: ProbeAttempt, showError: Boolean = true) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CaptionText(
                text = "#${attempt.index}  ${attempt.kind.short}  ${attempt.remoteIp ?: attempt.target}",
                color = BugeyeTheme.colors.textPrimary,
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            CaptionText(text = "${attempt.millis} ms  ", color = BugeyeTheme.colors.textSecondary)
            CaptionText(
                text = if (attempt.ok) "ok" else "failed",
                color = if (attempt.ok) BugeyeTheme.colors.successText else BugeyeTheme.colors.dangerText,
            )
        }
        if (showError) {
            CaptionText(
                text = attempt.error ?: attempt.detail,
                color = if (attempt.ok) BugeyeTheme.colors.textSecondary else BugeyeTheme.colors.dangerText,
            )
        }
        if (attempt.error != null && attempt.detail.isNotEmpty()) {
            var open by remember(attempt.index) { mutableStateOf(false) }
            CaptionText(
                text = if (open) "Hide details" else "Details",
                color = BugeyeTheme.colors.accentText,
                modifier = Modifier.clickable { open = !open }.padding(vertical = 2.dp),
            )
            if (open) CaptionText(text = attempt.detail, color = BugeyeTheme.colors.textSecondary)
        }
    }
}

private fun deviceLine(): String =
    "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}"
