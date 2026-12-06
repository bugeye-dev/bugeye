package dev.bugeye.runtime.perf

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.crashes.CrashKind
import dev.bugeye.runtime.crashes.CrashRecord
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.CaptionText
import dev.bugeye.runtime.theme.EmptyPane
import dev.bugeye.runtime.theme.HGap
import dev.bugeye.runtime.theme.RaisedCard
import dev.bugeye.runtime.theme.SubtitleText
import dev.bugeye.runtime.theme.TitleText
import dev.bugeye.runtime.theme.VGap
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The hub card's badge text, or null when nothing new has gone wrong since the screen was last open. */
@Composable
internal fun rememberPerfBadge(): String? {
    val hub = BugeyeHub.instance ?: return null
    val records by hub.crashLog.records.collectAsState()
    val seenAt by hub.perfAttention.seenAt.collectAsState()
    val unseen = remember(records, seenAt) { PerfAttention.unseen(records, seenAt) }
    return if (unseen > 0) "$unseen new since you last looked" else null
}

@Composable
internal fun PerfScreen(onSelect: (String) -> Unit) {
    val hub = BugeyeHub.instance
    if (hub == null) {
        EmptyPane("Bugeye not running", "The controller did not register.")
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
    PerfContent(monitor, records, onSelect)
}

/** Stateless apart from the monitor it reads, so a test can feed it readings and records. */
@Composable
internal fun PerfContent(monitor: PerfMonitor, records: List<CrashRecord>, onSelect: (String) -> Unit) {
    val allFreezes = remember(records) { records.filter { it.kind == CrashKind.HANG } }
    val freezes = remember(allFreezes) { allFreezes.filterNot { FreezeRecords.isShort(it) } }
    val shortFreezes = remember(allFreezes) { allFreezes.filter { FreezeRecords.isShort(it) } }
    val exits = remember(records) {
        records.filter {
            it.kind == CrashKind.UNCAUGHT || it.kind == CrashKind.CRASH ||
                it.kind == CrashKind.ABNORMAL_EXIT
        }
    }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        CaptionText(
            text = "Live while this screen is open, once a second",
            color = BugeyeTheme.colors.textSecondary,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        )
        Gauges(monitor)
        VGap.H12()
        Charts(monitor)
        VGap.H20()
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
        VGap.H20()
        RecordSection(
            title = "Crashes and kills (${exits.size})",
            note = "Abnormal exits are read from the system on the next launch (Android 11 and newer).",
            empty = "Nothing recorded.",
            records = exits,
            detail = { null },
            onSelect = onSelect,
        )
        VGap.H24()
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
private fun Gauges(monitor: PerfMonitor) {
    Row(
        modifier = Modifier.padding(horizontal = 20.dp).height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Gauge(
            "CPU",
            value = { monitor.now?.cpuPercent?.let { "%.0f%%".format(it) } ?: "-" },
            caption = { "of one core" },
            warn = { (monitor.now?.cpuPercent ?: 0f) > CPU_WARN },
        )
        Gauge(
            "Memory",
            value = { monitor.now?.let { "%.0f MB".format(it.memoryMb) } ?: "-" },
            caption = { monitor.now?.let { "heap %.0f of %.0f MB".format(it.heapUsedMb, it.heapMaxMb) } ?: "" },
            warn = { monitor.now?.let { it.heapUsedMb > it.heapMaxMb * HEAP_WARN } ?: false },
        )
        Gauge(
            "Frame rate",
            value = { monitor.now?.fps?.let { "$it fps" } ?: "-" },
            caption = { "smooth is 60 or more" },
            warn = { (monitor.now?.fps ?: Int.MAX_VALUE) < FPS_WARN },
        )
    }
}

/** Each lambda is read inside this card only, so a new reading recomposes three small cards. */
@Composable
private fun RowScope.Gauge(title: String, value: () -> String, caption: () -> String, warn: () -> Boolean) {
    RaisedCard(modifier = Modifier.weight(1f).fillMaxHeight()) {
        Column(modifier = Modifier.padding(12.dp)) {
            CaptionText(text = title.uppercase(), color = BugeyeTheme.colors.textSecondary)
            VGap.H4()
            TitleText(
                text = value(),
                color = if (warn()) BugeyeTheme.colors.warningText else BugeyeTheme.colors.textPrimary,
                maxLines = 1,
            )
            VGap.H2()
            CaptionText(text = caption(), color = BugeyeTheme.colors.textSecondary, maxLines = 2)
        }
    }
}

@Composable
private fun Charts(monitor: PerfMonitor) {
    RaisedCard(modifier = Modifier.padding(horizontal = 20.dp).fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Sparkline("CPU %", monitor.cpu, BugeyeTheme.colors.accentText, zeroBased = true, minSpan = CPU_MIN_SPAN)
            VGap.H12()
            Sparkline(
                "Memory MB",
                monitor.memory,
                BugeyeTheme.colors.successText,
                zeroBased = false,
                minSpan = MEMORY_MIN_SPAN,
            )
            VGap.H4()
            CaptionText(text = "Last 2 minutes watched", color = BugeyeTheme.colors.textSecondary)
        }
    }
}

@Composable
private fun Sparkline(label: String, series: Series, color: Color, zeroBased: Boolean, minSpan: Float) {
    Column {
        Row {
            CaptionText(text = label, color = BugeyeTheme.colors.textSecondary, modifier = Modifier.weight(1f))
            PeakLabel(series)
        }
        VGap.H4()
        // Reading `version` in the draw block redraws only this canvas.
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(CHART_HEIGHT)
                .clip(RoundedCornerShape(4.dp))
                .background(BugeyeTheme.colors.surface),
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
            drawPath(path, color, style = Stroke(width = 1.5.dp.toPx()))
        }
    }
}

@Composable
private fun PeakLabel(series: Series) {
    CaptionText(text = "max %.0f".format(series.peak), color = BugeyeTheme.colors.textSecondary)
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
    val dateFormat = remember { SimpleDateFormat("MMM d, HH:mm:ss", Locale.getDefault()) }
    var foldedOpen by rememberSaveable { mutableStateOf(false) }
    Column(modifier = Modifier.padding(horizontal = 20.dp)) {
        SubtitleText(text = title, color = BugeyeTheme.colors.textPrimary)
        VGap.H4()
        CaptionText(text = note, color = BugeyeTheme.colors.textSecondary)
        VGap.H8()
        if (records.isEmpty()) {
            CaptionText(text = empty, color = BugeyeTheme.colors.successText)
        }
        RecordRows(records, detail, dateFormat, muted = false, onSelect)
        if (folded.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.Button) { foldedOpen = !foldedOpen }
                    .semantics { stateDescription = if (foldedOpen) "Expanded" else "Collapsed" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CaptionText(
                    text = "$foldedTitle (${folded.size})",
                    color = BugeyeTheme.colors.textSecondary,
                    modifier = Modifier.weight(1f),
                )
                CaptionText(text = if (foldedOpen) "Hide" else "Show", color = BugeyeTheme.colors.textSecondary)
            }
            if (foldedOpen) RecordRows(folded, detail, dateFormat, muted = true, onSelect)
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
    records.take(MAX_ROWS).forEach { record ->
        Column(
            modifier = Modifier.fillMaxWidth().clickable { onSelect(record.id) }.padding(vertical = 6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CaptionText(text = record.kind.specName, color = record.tint())
                HGap.W8()
                CaptionText(
                    text = record.type,
                    color = BugeyeTheme.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                detail(record)?.let {
                    CaptionText(
                        text = it,
                        color = if (muted) BugeyeTheme.colors.textSecondary else BugeyeTheme.colors.warningText,
                    )
                }
            }
            CaptionText(
                text = dateFormat.format(Date(record.timestampMillis)),
                color = BugeyeTheme.colors.textSecondary,
            )
        }
    }
    if (records.size > MAX_ROWS) {
        VGap.H4()
        CaptionText(
            text = "Latest $MAX_ROWS of ${records.size}. The rest are under Activity, Crashes.",
            color = BugeyeTheme.colors.textSecondary,
        )
    }
}

private fun CrashRecord.tint(): Color = if (isFatal) BugeyeTheme.colors.dangerText else BugeyeTheme.colors.warningText

private val CHART_HEIGHT = 64.dp
private const val CPU_MIN_SPAN = 10f
private const val MEMORY_MIN_SPAN = 20f
private const val CPU_WARN = 90f
private const val HEAP_WARN = 0.85f
private const val FPS_WARN = 45
private const val MAX_ROWS = 8
