package dev.bugeye.runtime.startup

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.core.counted
import dev.bugeye.runtime.startup.LaunchSample
import dev.bugeye.runtime.storage.WipeDataButton
import dev.bugeye.runtime.theme.BodyText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.CaptionText
import dev.bugeye.runtime.theme.ReadOnlyNotice
import dev.bugeye.runtime.theme.SubtitleText
import dev.bugeye.runtime.theme.TitleText
import dev.bugeye.runtime.theme.VGap
import dev.bugeye.startup.LaunchMetric
import kotlin.math.roundToLong

private val METRIC_ORDER = LaunchMetric.entries.toList()

private fun LaunchMetric.title(): String = when (this) {
    LaunchMetric.COLD_START -> "Cold start"
    LaunchMetric.WARM_START -> "Warm start"
    LaunchMetric.HOT_START -> "Hot start"
    LaunchMetric.PRIMARY_CONTENT -> "Time to fully drawn — primary content"
    LaunchMetric.SECONDARY_CONTENT -> "Time to fully drawn — secondary content"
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
        EmptyState(title = "Bugeye not running", detail = "The controller did not register.")
        return
    }

    val samples by store.samples.collectAsState()
    val readOnlyReason by store.readOnlyReason.collectAsState()

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                CaptionText(
                    text = "Launch stats — up to the last ${LaunchStats.MAX_SAMPLES} launches per metric, with average",
                    color = BmOnSurfaceMuted,
                )
            }
            WipeDataButton(
                dialogTitle = "Clear launch stats?",
                dialogText = "Removes every stored launch sample. Cannot be undone.",
                onConfirm = { store.clear() },
            )
        }
        ReadOnlyNotice(readOnlyReason)
        VGap.H8()

        METRIC_ORDER.forEach { metric ->
            LaunchStatCard(metric = metric, records = samples[metric].orEmpty())
            VGap.H12()
        }
        VGap.H24()
    }
}

@Composable
private fun LaunchStatCard(metric: LaunchMetric, records: List<LaunchSample>) {
    var expanded by remember { mutableStateOf(false) }
    val latest = records.firstOrNull()
    val history = records.drop(1)

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .animateContentSize()
            .clickable(enabled = history.isNotEmpty()) { expanded = !expanded },
        shape = RoundedCornerShape(12.dp),
        color = BmCard,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    SubtitleText(text = metric.title(), color = BmOnSurface)
                    VGap.H4()
                    CaptionText(text = metric.subtitle(), color = BmOnSurfaceMuted)
                }
                if (history.isNotEmpty()) {
                    BodyText(text = if (expanded) "▴" else "▾", color = BmOnSurfaceMuted)
                }
            }
            VGap.H12()
            if (latest == null) {
                CaptionText(text = "No samples yet", color = BmOnSurfaceMuted)
            } else {
                TitleText(text = "${latest.durationMillis} ms", color = BmAccent)
                VGap.H4()
                if (history.isEmpty()) {
                    // The history list needs a second launch, which is why this card has no arrow yet.
                    CaptionText(text = "One launch so far. History appears after the next.", color = BmOnSurfaceMuted)
                } else {
                    val average = records.map { it.durationMillis }.average().roundToLong()
                    CaptionText(text = "Avg over ${records.size}: $average ms", color = BmOnSurfaceMuted)
                }
            }

            if (expanded && history.isNotEmpty()) {
                VGap.H12()
                history.forEachIndexed { index, record ->
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        CaptionText(
                            text = "${counted(index + 1, "launch", "launches")} ago",
                            color = BmOnSurfaceMuted,
                            modifier = Modifier.weight(1f),
                        )
                        CaptionText(text = "${record.durationMillis} ms", color = BmOnSurface)
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyState(title: String, detail: String) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TitleText(text = title, color = BmOnSurface)
        VGap.H8()
        BodyText(text = detail, color = BmOnSurfaceMuted)
    }
}

private val BmCard: Color get() = BugeyeTheme.colors.surface
private val BmOnSurface: Color get() = BugeyeTheme.colors.textPrimary
private val BmOnSurfaceMuted: Color get() = BugeyeTheme.colors.textSecondary
private val BmAccent: Color get() = BugeyeTheme.colors.accentText
