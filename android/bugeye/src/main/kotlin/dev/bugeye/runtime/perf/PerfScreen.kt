package dev.bugeye.runtime.perf

import android.app.Activity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import dev.bugeye.Bugeye
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.crashes.CrashKind
import dev.bugeye.runtime.crashes.CrashRecord
import dev.bugeye.runtime.theme.BugeyeRadius
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.Callout
import dev.bugeye.runtime.theme.Card
import dev.bugeye.runtime.theme.DisclosureChevron
import dev.bugeye.runtime.theme.EmptyState
import dev.bugeye.runtime.theme.Icon
import dev.bugeye.runtime.theme.IconTile
import dev.bugeye.runtime.theme.ListCard
import dev.bugeye.runtime.theme.ListRow
import dev.bugeye.runtime.theme.SectionHeader
import dev.bugeye.runtime.theme.Symbol
import dev.bugeye.runtime.theme.ToneKind
import dev.bugeye.runtime.theme.Unfold
import dev.bugeye.runtime.theme.VGap
import dev.bugeye.runtime.theme.tnum
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlinx.coroutines.launch

/** How many freezes and abnormal exits are new since the screen was last open. */
@Composable
internal fun rememberPerfUnseen(): Int {
    val hub = BugeyeHub.instance ?: return 0
    val records by hub.crashLog.records.collectAsState()
    val seenAt by hub.perfAttention.seenAt.collectAsState()
    return remember(records, seenAt) { PerfAttention.unseen(records, seenAt) }
}

@Composable
internal fun PerfScreen(onSelect: (String) -> Unit) {
    val hub = BugeyeHub.instance
    if (hub == null) {
        EmptyState(Symbol.Error, "Bugeye not running", "The controller did not register.", tone = ToneKind.Danger)
        return
    }
    val monitor = hub.perf
    val attention = hub.perfAttention

    SampleWhileResumed(monitor)
    DisposableEffect(attention) {
        attention.markSeen()
        onDispose { attention.markSeen() }
    }

    val records by hub.crashLog.records.collectAsState()
    PerfContent(monitor, hub.hostFrames.last, records, onSelect)
}

/** Stateless apart from the monitor it reads, so a test can feed it readings and records. */
@Composable
internal fun PerfContent(monitor: PerfMonitor, hostFps: Int?, records: List<CrashRecord>, onSelect: (String) -> Unit) {
    val allFreezes = remember(records) { records.filter { it.kind == CrashKind.HANG } }
    val freezes = remember(allFreezes) { allFreezes.filterNot { FreezeRecords.isShort(it) } }
    val shortFreezes = remember(allFreezes) { allFreezes.filter { FreezeRecords.isShort(it) } }
    val exits = remember(records) {
        records.filter {
            it.kind == CrashKind.UNCAUGHT || it.kind == CrashKind.CRASH ||
                it.kind == CrashKind.ABNORMAL_EXIT
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(
            rememberScrollState(),
        ).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BugeyeText(
            "Live while this screen is open, once a second",
            BugeyeType.supporting,
            color = BugeyeTheme.colors.textSecondary,
        )
        Gauges(monitor, hostFps)
        Charts(monitor)
        RecordSection(
            title = "Freezes (${freezes.size})",
            note = "${FreezeRecords.BADGE_THRESHOLD_MS} ms or more raises the badge. " +
                "The top app frame is what blocked it.",
            empty = "No freezes of ${FreezeRecords.BADGE_THRESHOLD_MS} ms or more.",
            records = freezes,
            detail = { it.details["duration-ms"]?.let { ms -> "$ms ms" } },
            folded = shortFreezes,
            foldedTitle = "Short freezes",
            onSelect = onSelect,
        )
        RecordSection(
            title = "Crashes and kills (${exits.size})",
            note = "Abnormal exits are read from the system on the next launch (Android 11 and newer).",
            empty = "Nothing recorded.",
            records = exits,
            detail = { null },
            onSelect = onSelect,
        )
    }
}

/** Sampling is paid for only while the screen is on top. */
@Composable
private fun SampleWhileResumed(monitor: PerfMonitor) {
    val owner = LocalContext.current as? LifecycleOwner
    DisposableEffect(owner, monitor) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> monitor.start()
                Lifecycle.Event.ON_PAUSE -> monitor.stop()
                else -> Unit
            }
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose {
            owner?.lifecycle?.removeObserver(observer)
            monitor.stop()
        }
    }
}

@Composable
private fun Gauges(monitor: PerfMonitor, hostFps: Int?) {
    Row(
        modifier = Modifier.height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Gauge(
            "CPU",
            value = { monitor.now?.cpuPercent?.let { "%.0f%%".format(it) } ?: "—" },
            caption = { "of one core" },
            warn = { (monitor.now?.cpuPercent ?: 0f) > CPU_WARN },
        )
        Gauge(
            "Memory",
            value = { monitor.now?.let { "%.0f MB".format(it.memoryMb) } ?: "—" },
            caption = { monitor.now?.let { "heap %.0f of %.0f MB".format(it.heapUsedMb, it.heapMaxMb) } ?: "" },
            warn = { monitor.now?.let { it.heapUsedMb > it.heapMaxMb * HEAP_WARN } ?: false },
        )
        Gauge(
            "Frame rate",
            // Bugeye's own screens are not the app's, so this is the app's rate as Bugeye opened.
            value = { hostFps?.let { "$it fps" } ?: "—" },
            caption = { "Your app, before Bugeye" },
            warn = { (hostFps ?: Int.MAX_VALUE) < FPS_WARN },
        )
    }
}

/** Each lambda is read inside this card only, so a new reading recomposes three small cards. */
@Composable
private fun RowScope.Gauge(title: String, value: () -> String, caption: () -> String, warn: () -> Boolean) {
    val colors = BugeyeTheme.colors
    Card(modifier = Modifier.weight(1f).fillMaxHeight(), padding = 14.dp) {
        BugeyeText(
            value(),
            BugeyeType.sectionTitle.tnum,
            color = if (warn()) colors.warningText else colors.violet.ink,
            maxLines = 1,
            overflow = TextOverflow.Clip,
        )
        VGap.H2()
        BugeyeText(title, BugeyeType.supportingStrong, maxLines = 1)
        BugeyeText(caption(), BugeyeType.supporting, color = colors.textSecondary, maxLines = 3)
    }
}

@Composable
private fun Charts(monitor: PerfMonitor) {
    val colors = BugeyeTheme.colors
    Card {
        Sparkline("CPU %", monitor.cpu, colors.accentText, zeroBased = true, minSpan = CPU_MIN_SPAN)
        VGap.H16()
        Sparkline("Memory MB", monitor.memory, colors.successText, zeroBased = false, minSpan = MEMORY_MIN_SPAN)
        VGap.H8()
        BugeyeText("Last 2 minutes watched", BugeyeType.supporting, color = colors.textSecondary)
    }
}

@Composable
private fun Sparkline(label: String, series: Series, color: Color, zeroBased: Boolean, minSpan: Float) {
    val colors = BugeyeTheme.colors
    Column {
        Row {
            BugeyeText(label, BugeyeType.supportingStrong, modifier = Modifier.weight(1f))
            BugeyeText("max %.0f".format(series.peak), BugeyeType.supporting.tnum, color = colors.textSecondary)
        }
        VGap.H8()
        // Reading `version` in the draw block redraws only this canvas.
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(CHART_HEIGHT)
                .clip(RoundedCornerShape(BugeyeRadius.sm))
                .background(colors.subtle),
        ) {
            series.version
            if (series.size < 2) return@Canvas
            val axis = ChartAxis.fit(series.low, series.peak, zeroBased, minSpan)
            val step = size.width / (series.capacity - 1)
            val offset = (series.capacity - series.size) * step
            val path = Path()
            for (i in 0 until series.size) {
                val x = offset + i * step
                val y = size.height * (1 - axis.fraction(series[i]))
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
private fun RecordSection(
    title: String,
    note: String,
    empty: String,
    records: List<CrashRecord>,
    detail: (CrashRecord) -> String?,
    onSelect: (String) -> Unit,
    folded: List<CrashRecord> = emptyList(),
    foldedTitle: String = "",
) {
    val colors = BugeyeTheme.colors
    val dateFormat = remember { SimpleDateFormat("MMM d, HH:mm:ss", Locale.getDefault()) }
    var foldedOpen by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(title)
        BugeyeText(note, BugeyeType.supporting, color = colors.textSecondary, overflow = TextOverflow.Visible)
        if (records.isEmpty()) {
            Callout(Symbol.Check, ToneKind.Green, "All clear", empty)
        } else {
            ListCard { RecordRows(records, detail, dateFormat, muted = false, onSelect) }
        }
        if (folded.isNotEmpty()) {
            ListCard {
                ListRow(
                    title = "$foldedTitle (${folded.size})",
                    trailing = {
                        DisclosureChevron(foldedOpen, colors.textTertiary)
                    },
                    chevron = false,
                    divider = foldedOpen,
                    onClick = { foldedOpen = !foldedOpen },
                )
                Unfold(foldedOpen, folded.size) {
                    Column { RecordRows(folded, detail, dateFormat, muted = true, onSelect) }
                }
            }
        }
        if (records.size > MAX_ROWS) {
            BugeyeText(
                "Latest $MAX_ROWS of ${records.size}. The rest are under Activity, Crashes.",
                BugeyeType.supporting,
                color = colors.textSecondary,
            )
        }
    }
}

@Composable
private fun RecordRows(
    records: List<CrashRecord>,
    detail: (CrashRecord) -> String?,
    dateFormat: SimpleDateFormat,
    muted: Boolean,
    onSelect: (String) -> Unit,
) {
    val colors = BugeyeTheme.colors
    val shown = records.take(MAX_ROWS)
    shown.forEachIndexed { index, record ->
        ListRow(
            title = record.type,
            subtitle = dateFormat.format(Date(record.timestampMillis)),
            leading = { IconTile(Symbol.Error, if (record.isFatal) ToneKind.Danger else ToneKind.Amber) },
            trailing = detail(record)?.let { text ->
                {
                    BugeyeText(
                        text,
                        BugeyeType.supportingStrong.tnum,
                        color = if (muted) colors.textSecondary else colors.warningText,
                    )
                }
            },
            chevron = false,
            divider = index < shown.lastIndex,
            onClick = { onSelect(record.id) },
        )
    }
}

private val CHART_HEIGHT = 72.dp
private const val CPU_MIN_SPAN = 10f
private const val MEMORY_MIN_SPAN = 20f
private const val CPU_WARN = 90f
private const val HEAP_WARN = 0.85f
private const val FPS_WARN = 45
private const val MAX_ROWS = 8
