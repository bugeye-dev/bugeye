package dev.bugeye.runtime.startup

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.bugeye.Bugeye
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.core.counted
import dev.bugeye.runtime.core.formatDuration
import dev.bugeye.runtime.storage.WipeDataButton
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.Divider
import dev.bugeye.runtime.theme.EmptyState
import dev.bugeye.runtime.theme.IconTile
import dev.bugeye.runtime.theme.ListCard
import dev.bugeye.runtime.theme.ListRow
import dev.bugeye.runtime.theme.ReadOnlyNotice
import dev.bugeye.runtime.theme.SectionHeader
import dev.bugeye.runtime.theme.Symbol
import dev.bugeye.runtime.theme.ToneKind
import dev.bugeye.runtime.theme.Unfold
import dev.bugeye.runtime.theme.tnum
import dev.bugeye.startup.LaunchMetric
import kotlin.math.roundToLong
import kotlinx.coroutines.launch

private val METRIC_ORDER = LaunchMetric.entries.toList()

private fun LaunchMetric.title(): String = when (this) {
    LaunchMetric.COLD_START -> "Cold start"
    LaunchMetric.WARM_START -> "Warm start"
    LaunchMetric.HOT_START -> "Hot start"
    LaunchMetric.PRIMARY_CONTENT -> "Fully drawn, primary"
    LaunchMetric.SECONDARY_CONTENT -> "Fully drawn, secondary"
}

private fun LaunchMetric.subtitle(): String = when (this) {
    LaunchMetric.COLD_START -> "Process created fresh, first frame of the app"
    LaunchMetric.WARM_START -> "Activity recreated, process already alive"
    LaunchMetric.HOT_START -> "App brought back from the background"
    LaunchMetric.PRIMARY_CONTENT -> "Launch to the first screen you marked as fully drawn"
    LaunchMetric.SECONDARY_CONTENT -> "Launch to the second screen you marked as fully drawn"
}

@Composable
internal fun LaunchStatsScreen() {
    val store = BugeyeHub.instance?.launchStats
    if (store == null) {
        EmptyState(Symbol.Error, "Bugeye not running", "The controller did not register.", tone = ToneKind.Danger)
        return
    }

    val samples by store.samples.collectAsState()
    val readOnlyReason by store.readOnlyReason.collectAsState()

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(
            rememberScrollState(),
        ).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SectionHeader(
            title = "Last ${LaunchStats.MAX_SAMPLES} launches",
            trailing = {
                WipeDataButton(
                    dialogTitle = "Clear launch stats?",
                    dialogText = "Removes every stored launch sample. Cannot be undone.",
                    onConfirm = { store.clear() },
                )
            },
        )
        ReadOnlyNotice(readOnlyReason, modifier = Modifier.padding(horizontal = 0.dp))
        METRIC_ORDER.forEach { metric -> LaunchStatCard(metric, samples[metric].orEmpty()) }
    }
}

@Composable
private fun LaunchStatCard(metric: LaunchMetric, records: List<LaunchSample>) {
    var expanded by remember { mutableStateOf(false) }
    val colors = BugeyeTheme.colors
    val latest = records.firstOrNull()
    val history = records.drop(1)

    ListCard {
        ListRow(
            title = metric.title(),
            subtitle = metric.subtitle(),
            leading = { IconTile(Symbol.Speed, ToneKind.Green) },
            trailing = {
                if (latest == null) {
                    BugeyeText("No samples", BugeyeType.supporting, color = colors.textSecondary, maxLines = 1)
                } else {
                    BugeyeText(formatDuration(latest.durationMillis), BugeyeType.titleLarge.tnum, maxLines = 1)
                }
            },
            chevron = history.isNotEmpty(),
            divider = expanded,
            onClick = if (history.isNotEmpty()) ({ expanded = !expanded }) else null,
        )
        Unfold(expanded && history.isNotEmpty(), history.size) {
            Column {
                val average = records.map { it.durationMillis }.average().roundToLong()
                ListRow(
                    title = "Average over ${records.size}",
                    trailing = { BugeyeText(formatDuration(average), BugeyeType.bodyStrong.tnum) },
                    chevron = false,
                )
                history.forEachIndexed { index, record ->
                    ListRow(
                        title = "${counted(index + 1, "launch", "launches")} ago",
                        trailing = {
                            BugeyeText(
                                formatDuration(record.durationMillis),
                                BugeyeType.body.tnum,
                                color = colors.textSecondary,
                            )
                        },
                        chevron = false,
                        divider = index < history.lastIndex,
                    )
                }
            }
        }
        if (latest != null && history.isEmpty()) {
            Divider()
            BugeyeText(
                "One launch so far. History appears after the next.",
                BugeyeType.supporting,
                color = colors.textSecondary,
                modifier = Modifier.padding(12.dp),
                overflow = TextOverflow.Visible,
            )
        }
    }
}
