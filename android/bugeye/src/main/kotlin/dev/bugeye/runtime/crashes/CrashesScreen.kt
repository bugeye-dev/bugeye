package dev.bugeye.runtime.crashes

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.events.LOG_PAGE_SIZE
import dev.bugeye.runtime.events.LogAccent
import dev.bugeye.runtime.events.LogActionButton
import dev.bugeye.runtime.events.LogEmptyState
import dev.bugeye.runtime.events.LogError
import dev.bugeye.runtime.events.LogKeyValue
import dev.bugeye.runtime.events.LogOnSurface
import dev.bugeye.runtime.events.LogOnSurfaceMuted
import dev.bugeye.runtime.events.LogSearchField
import dev.bugeye.runtime.events.LogSection
import dev.bugeye.runtime.events.LogWarning
import dev.bugeye.runtime.events.logDateFormat
import dev.bugeye.runtime.events.logTimeFormat
import dev.bugeye.runtime.storage.WipeDataButton
import dev.bugeye.runtime.theme.CaptionText
import dev.bugeye.runtime.theme.HGap
import dev.bugeye.runtime.theme.SubtitleText
import dev.bugeye.runtime.theme.TitleText
import dev.bugeye.runtime.theme.VGap
import java.util.Date
import dev.bugeye.crashes.CrashEntry

@Composable
internal fun CrashesList(onSelect: (Long) -> Unit) {
    val store = BugeyeHub.instance?.crashLog
    if (store == null) {
        LogEmptyState("Bugeye not running", "The controller did not register.")
        return
    }

    val records by store.records.collectAsState()
    var query by remember { mutableStateOf("") }
    var visibleCount by remember { mutableIntStateOf(LOG_PAGE_SIZE) }

    val filtered = remember(records, query) {
        if (query.isBlank()) {
            records
        } else {
            records.filter {
                it.type.contains(query, true) ||
                    it.message.orEmpty().contains(query, true) ||
                    it.kind.name.contains(query, true) ||
                    it.outcome.name.contains(query, true)
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        LogSearchField(query) {
            query = it
            visibleCount = LOG_PAGE_SIZE
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CaptionText(
                text = "${filtered.size} of ${records.size} entries · persisted",
                color = LogOnSurfaceMuted,
                modifier = Modifier.weight(1f),
            )
            WipeDataButton(
                dialogTitle = "Clear crashes?",
                dialogText = "Discards all ${records.size} entries and deletes the file they are " +
                    "persisted in. This is the one log that survives restarts.",
                onConfirm = {
                    store.clear()
                    visibleCount = LOG_PAGE_SIZE
                },
            )
        }

        if (filtered.isEmpty()) {
            LogEmptyState(
                "No crashes recorded",
                "Crashes, handled errors and breadcrumbs land here and survive restarts.",
            )
            return
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(filtered.take(visibleCount), key = { it.id }) { record ->
                CrashRow(record) { onSelect(record.id) }
            }
            if (visibleCount < filtered.size) {
                item(key = "more") {
                    TextButton(onClick = { visibleCount += LOG_PAGE_SIZE }) {
                        CaptionText(text = "Load more", color = LogAccent)
                    }
                }
            }
        }
    }
}

@Composable
private fun CrashRow(record: CrashEntry, onClick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SubtitleText(text = record.kind.name, color = record.outcome.color())
            HGap.W8()
            SubtitleText(
                text = record.type,
                color = LogOnSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        VGap.H4()
        CaptionText(
            text = record.message.orEmpty().ifBlank { "(no message)" },
            color = LogOnSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        VGap.H4()
        CaptionText(
            text = "${logTimeFormat.format(Date(record.timestampMillis))}  ·  " +
                "${record.outcome.label()}  ·  ${record.threadName.orEmpty()}",
            color = LogOnSurfaceMuted,
        )
    }
}

@Composable
internal fun CrashDetailScreen(recordId: Long) {
    val record = remember(recordId) { BugeyeHub.instance?.crashLog?.findById(recordId) }
    if (record == null) {
        LogEmptyState("Entry no longer available", "It was cleared.")
        return
    }

    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val copy: (String, String) -> Unit = { label, value ->
        clipboard.setText(AnnotatedString(value))
        Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
    ) {
        TitleText(text = record.type, color = LogOnSurface)
        VGap.H4()
        CaptionText(text = record.message.orEmpty(), color = LogOnSurfaceMuted)
        VGap.H16()

        LogSection("Summary") {
            LogKeyValue("Kind", record.kind.name)
            LogKeyValue("Outcome", record.outcome.label())
            LogKeyValue("Thread", record.threadName.orEmpty())
            LogKeyValue("When", logDateFormat.format(Date(record.timestampMillis)))
        }

        if (record.outcome == CrashEntry.Outcome.SUPPRESSED) {
            VGap.H8()
            CaptionText(
                text = "This was suppressed by the host app's own handler, so the app did not crash.",
                color = LogWarning,
            )
        }

        record.stackTrace?.takeIf { it.isNotBlank() }?.let { trace ->
            LogSection(
                title = "Stack trace",
                action = { LogActionButton("Copy") { copy("Stack trace", trace) } },
            ) {
                CaptionText(text = trace, color = LogOnSurface)
            }
        }
        VGap.H24()
    }
}

private fun CrashEntry.Outcome.color(): Color = when (this) {
    CrashEntry.Outcome.FATAL -> LogError
    CrashEntry.Outcome.SUPPRESSED -> LogWarning

    CrashEntry.Outcome.REPORTED -> LogAccent
    CrashEntry.Outcome.NONE -> LogOnSurfaceMuted
}

private fun CrashEntry.Outcome.label(): String = when (this) {
    CrashEntry.Outcome.FATAL -> "crashed the app"
    CrashEntry.Outcome.SUPPRESSED -> "suppressed"
    CrashEntry.Outcome.REPORTED -> "reported"
    CrashEntry.Outcome.NONE -> "breadcrumb"
}
