package dev.bugeye.runtime.connectivity

import android.content.Intent
import android.os.Build
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.core.counted
import dev.bugeye.runtime.core.formatDuration
import dev.bugeye.runtime.theme.BugeyeButton
import dev.bugeye.runtime.theme.BugeyeField
import dev.bugeye.runtime.theme.BugeyeSelect
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.ButtonStyle
import dev.bugeye.runtime.theme.Callout
import dev.bugeye.runtime.theme.Divider
import dev.bugeye.runtime.theme.EmptyState
import dev.bugeye.runtime.theme.FooterBar
import dev.bugeye.runtime.theme.IconTile
import dev.bugeye.runtime.theme.InfoCard
import dev.bugeye.runtime.theme.InfoRow
import dev.bugeye.runtime.theme.ListCard
import dev.bugeye.runtime.theme.ListRow
import dev.bugeye.runtime.theme.SectionHeader
import dev.bugeye.runtime.theme.Symbol
import dev.bugeye.runtime.theme.Tabs
import dev.bugeye.runtime.theme.ToneKind
import dev.bugeye.runtime.theme.copySwap
import dev.bugeye.runtime.theme.rememberCopier
import dev.bugeye.runtime.theme.rememberReducedMotion
import dev.bugeye.runtime.theme.tnum
import java.net.URL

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
    val colors = BugeyeTheme.colors
    val host = ProbeTarget.hostFrom(target)
    val finished = state.attempts.isNotEmpty() && !state.running
    // Results belong to the host that was run; once the field moves on they are dimmed, not trusted.
    val stale = state.attempts.isNotEmpty() && !state.running && state.host != host
    val dim = Modifier.alpha(if (stale) STALE_ALPHA else 1f)

    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                BugeyeText(
                    "Test the connection to a host from this device, on this network",
                    BugeyeType.supporting,
                    color = colors.textSecondary,
                    overflow = TextOverflow.Visible,
                )
            }
            item { NetworkCard(network) }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TargetField(target, hosts, enabled = !state.running, onChange = onTargetChange)
                    val typed = target.trim()
                    if (host == null || host != typed) {
                        BugeyeText(
                            host ?: "Enter a host such as example.com",
                            BugeyeType.supporting,
                            color = if (host == null) colors.dangerText else colors.textSecondary,
                        )
                    }
                    Tabs(
                        labels = ATTEMPT_CHOICES.map { "$it per test" },
                        selected = attemptChoice,
                        onSelect = { if (!state.running) onAttemptChoice(it) },
                    )
                    if (stale) {
                        Callout(
                            Symbol.Info,
                            ToneKind.Amber,
                            "Results are for ${state.host}",
                            "Run again for ${host ?: "the new host"}.",
                        )
                    }
                }
            }
            if (state.attempts.isNotEmpty()) {
                item { Box(modifier = dim) { SummaryCard(state) } }
                item { SectionHeader("Attempts", modifier = dim) }
                items(ProbeReport.items(state.attempts), key = { it.key }) { item ->
                    Box(modifier = dim) {
                        when (item) {
                            is AttemptItem.Single -> ListCard { AttemptRow(item.attempt, divider = false) }
                            is AttemptItem.FailureGroup -> FailureGroupRow(item)
                        }
                    }
                }
            } else if (!state.running) {
                item {
                    EmptyState(
                        Symbol.NetworkCheck,
                        "Run a test",
                        "See how this device reaches the host.",
                        tone = ToneKind.Blue,
                    )
                }
            }
        }
        FooterBar {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                BugeyeText(
                    if (stale) "Last run: ${state.host}, ${state.status}" else state.status,
                    BugeyeType.supporting,
                    color = colors.textSecondary,
                    maxLines = 2,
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
}

private const val STALE_ALPHA = 0.4f

@Composable
private fun NetworkCard(network: NetworkSnapshot) {
    InfoCard {
        val rows = network.rows()
        rows.forEachIndexed { i, (key, value) -> InfoRow(key, value, divider = i < rows.lastIndex) }
    }
}

@Composable
private fun TargetField(value: String, hosts: List<String>, enabled: Boolean, onChange: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BugeyeField(
            value = value,
            onValueChange = onChange,
            enabled = enabled,
            label = "Host",
            placeholder = "Paste a URL or a host",
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
        if (hosts.isNotEmpty()) {
            BugeyeSelect(
                options = hosts,
                selectedIndex = hosts.indexOf(value).coerceAtLeast(0),
                onSelect = { onChange(hosts[it]) },
                label = "Known hosts",
            )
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
    val copy = rememberCopier()
    val context = LocalContext.current
    val reduced = rememberReducedMotion()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (running) {
            BugeyeButton("Cancel", onCancel, modifier = Modifier.weight(1f), destructive = true)
        } else {
            BugeyeButton("Run", onRun, modifier = Modifier.weight(1f), enabled = canRun, leading = Symbol.PlayArrow)
        }
        val copied = copy.copied != null
        BugeyeButton(
            if (copied) "Copied" else "Copy",
            onClick = { copy("Report", reportText()) },
            style = ButtonStyle.Ghost,
            enabled = canShare,
            leading = if (copied) Symbol.Check else Symbol.ContentCopy,
            swap = { copySwap(reduced) },
        )
        BugeyeButton(
            "Share",
            onClick = {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, reportText())
                context.startActivity(Intent.createChooser(send, null))
            },
            style = ButtonStyle.Ghost,
            enabled = canShare,
            leading = Symbol.IosShare,
        )
    }
}

@Composable
private fun SummaryCard(state: ProbeState) {
    val colors = BugeyeTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(
            title = "Summary",
            trailing = {
                BugeyeText(
                    "Resolved ${counted(state.resolvedIps.size, "address", "addresses")}",
                    BugeyeType.supporting,
                    color = colors.textSecondary,
                )
            },
        )
        ListCard {
            val tallies = ProbeReport.tallyByKind(state.attempts)
            val rows = ProbeReport.byAddress(state.attempts)
            val showAddresses = rows.size > 1 || rows.any { !it.default.allGood || !it.tls12.allGood }
            tallies.forEachIndexed { i, tally ->
                TallyRow(tally.label, tally, divider = i < tallies.lastIndex || showAddresses)
            }
            if (showAddresses) {
                BugeyeText(
                    "Direct to each address: default TLS, then TLS 1.2",
                    BugeyeType.supporting,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(start = 12.dp, top = 12.dp, end = 12.dp),
                    overflow = TextOverflow.Visible,
                )
                rows.forEachIndexed { i, row ->
                    ListRow(
                        title = row.address,
                        trailing = {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                BugeyeText(
                                    row.default.text,
                                    BugeyeType.supportingStrong.tnum,
                                    color = tallyColor(row.default),
                                )
                                BugeyeText(
                                    row.tls12.text,
                                    BugeyeType.supportingStrong.tnum,
                                    color = tallyColor(row.tls12),
                                )
                            }
                        },
                        chevron = false,
                        divider = i < rows.lastIndex,
                    )
                }
            }
        }
    }
}

@Composable
private fun TallyRow(label: String, tally: Tally, divider: Boolean) {
    ListRow(
        title = label,
        trailing = { BugeyeText(tally.text, BugeyeType.supportingStrong.tnum, color = tallyColor(tally)) },
        chevron = false,
        divider = divider,
    )
}

@Composable
private fun tallyColor(tally: Tally): Color = when {
    tally.allGood -> BugeyeTheme.colors.successText
    tally.ok == 0 -> BugeyeTheme.colors.dangerText
    else -> BugeyeTheme.colors.warningText
}

@Composable
private fun FailureGroupRow(group: AttemptItem.FailureGroup) {
    var open by remember(group.key) { mutableStateOf(false) }
    ListCard(modifier = Modifier.animateContentSize()) {
        ListRow(
            title = group.title,
            leading = { IconTile(Symbol.Error, ToneKind.Danger) },
            trailing = {
                BugeyeText(if (open) "Hide" else "Show", BugeyeType.link, color = BugeyeTheme.colors.accentText)
            },
            chevron = false,
            divider = open,
            onClick = { open = !open },
        )
        if (open) {
            group.attempts.forEachIndexed { i, a ->
                AttemptRow(
                    a,
                    showError = false,
                    divider =
                        i < group.attempts.lastIndex,
                )
            }
        }
    }
}

@Composable
private fun AttemptRow(attempt: ProbeAttempt, showError: Boolean = true, divider: Boolean = true) {
    val colors = BugeyeTheme.colors
    var open by remember(attempt.index) { mutableStateOf(false) }
    val hasDetail = attempt.error != null && attempt.detail.isNotEmpty()
    Column {
        ListRow(
            title = "#${attempt.index}  ${attempt.kind.short}  ${attempt.remoteIp ?: attempt.target}",
            subtitle = if (showError) attempt.error ?: attempt.detail else null,
            trailing = {
                Column(horizontalAlignment = Alignment.End) {
                    BugeyeText(formatDuration(attempt.millis), BugeyeType.supporting.tnum, color = colors.textSecondary)
                    BugeyeText(
                        if (attempt.ok) "ok" else "failed",
                        BugeyeType.supportingStrong,
                        color = if (attempt.ok) colors.successText else colors.dangerText,
                    )
                }
            },
            chevron = false,
            divider = divider && !open,
            onClick = if (hasDetail) ({ open = !open }) else null,
        )
        if (open) {
            BugeyeText(
                attempt.detail,
                BugeyeType.mono,
                color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                overflow = TextOverflow.Visible,
            )
            if (divider) Divider()
        }
    }
}

private fun deviceLine(): String =
    "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}"
