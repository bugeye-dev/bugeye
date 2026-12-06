package dev.bugeye.runtime.crashes

import android.graphics.Outline
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.bugeye.Bugeye
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.core.counted
import dev.bugeye.runtime.events.LOG_PAGE_SIZE
import dev.bugeye.runtime.events.LogEmptyState
import dev.bugeye.runtime.events.LogKeyValue
import dev.bugeye.runtime.events.LogOnSurfaceMuted
import dev.bugeye.runtime.events.LogSearchField
import dev.bugeye.runtime.events.LogSection
import dev.bugeye.runtime.events.logDateFormat
import dev.bugeye.runtime.events.logTimeFormat
import dev.bugeye.runtime.storage.WipeDataButton
import dev.bugeye.runtime.theme.BugeyeButton
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.ButtonSize
import dev.bugeye.runtime.theme.ButtonStyle
import dev.bugeye.runtime.theme.Callout
import dev.bugeye.runtime.theme.Card
import dev.bugeye.runtime.theme.CodeBlock
import dev.bugeye.runtime.theme.EmptyState
import dev.bugeye.runtime.theme.IconTile
import dev.bugeye.runtime.theme.ListCard
import dev.bugeye.runtime.theme.ListRow
import dev.bugeye.runtime.theme.ReadOnlyNotice
import dev.bugeye.runtime.theme.Symbol
import dev.bugeye.runtime.theme.ToneKind
import dev.bugeye.runtime.theme.tnum
import java.util.Date

@Composable
internal fun CrashesList(onSelect: (String) -> Unit) {
    val store = BugeyeHub.instance?.crashLog
    if (store == null) {
        LogEmptyState("Bugeye not running", "The controller did not register.")
        return
    }

    val records by store.records.collectAsState()
    val readOnlyReason by store.readOnlyReason.collectAsState()
    var query by remember { mutableStateOf("") }
    var visibleCount by remember { mutableIntStateOf(LOG_PAGE_SIZE) }

    val filtered = remember(records, query) {
        if (query.isBlank()) {
            records
        } else {
            records.filter {
                it.type.contains(query, true) ||
                    it.message.orEmpty().contains(query, true) ||
                    it.kind.specName.contains(query, true) ||
                    it.outcomeLabel.contains(query, true)
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ReadOnlyNotice(readOnlyReason)
        LogSearchField(query) {
            query = it
            visibleCount = LOG_PAGE_SIZE
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BugeyeText(
                "${filtered.size} of ${counted(records.size, "entry", "entries")} · persisted",
                BugeyeType.supporting.tnum,
                color = LogOnSurfaceMuted,
                modifier = Modifier.weight(1f),
            )
            WipeDataButton(
                dialogTitle = "Clear crashes?",
                dialogText =
                    "Discards all ${counted(records.size, "entry", "entries")} and deletes the file they are " +
                        "persisted in. This is the one log that survives restarts.",
                onConfirm = {
                    store.clear()
                    visibleCount = LOG_PAGE_SIZE
                },
            )
        }

        if (filtered.isEmpty()) {
            EmptyState(
                Symbol.Error,
                "No crashes recorded",
                "Crashes, handled errors and breadcrumbs land here and survive restarts.",
                tone = ToneKind.Green,
            )
            return
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "records") {
                val shown = filtered.take(visibleCount)
                ListCard {
                    shown.forEachIndexed { index, record ->
                        CrashRow(record, divider = index < shown.lastIndex) { onSelect(record.id) }
                    }
                }
            }
            if (visibleCount < filtered.size) {
                item(key = "more") {
                    BugeyeButton(
                        "Load more",
                        onClick = { visibleCount += LOG_PAGE_SIZE },
                        style = ButtonStyle.Outline,
                        size = ButtonSize.Small,
                    )
                }
            }
        }
    }
}

@Composable
private fun CrashRow(record: CrashRecord, divider: Boolean, onClick: () -> Unit) {
    ListRow(
        title = record.type,
        subtitle = record.message.orEmpty().ifBlank { "(no message)" },
        leading = { IconTile(record.symbol(), record.tone()) },
        trailing = {
            BugeyeText(
                logTimeFormat.format(Date(record.timestampMillis)),
                BugeyeType.supporting.tnum,
                color = LogOnSurfaceMuted,
            )
        },
        chevron = false,
        divider = divider,
        onClick = onClick,
    )
}

@Composable
internal fun CrashDetailScreen(recordId: String) {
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
        modifier = Modifier.fillMaxSize().verticalScroll(
            rememberScrollState(),
        ).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Card(padding = 14.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconTile(record.symbol(), record.tone(), size = 44.dp)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    BugeyeText(record.type, BugeyeType.titleLarge)
                    BugeyeText(
                        record.message.orEmpty().ifBlank {
                            "(no message)"
                        },
                        BugeyeType.supporting,
                        color = LogOnSurfaceMuted,
                        overflow = TextOverflow.Visible,
                    )
                }
            }
        }

        if (record.isSuppressed) {
            Callout(
                Symbol.Info,
                ToneKind.Amber,
                "Suppressed",
                "The host app's own handler caught this, so the app did not crash.",
            )
        }

        LogSection("Summary") {
            LogKeyValue("Kind", record.kind.specName)
            LogKeyValue("Outcome", record.outcomeLabel)
            LogKeyValue("Thread", record.threadName.orEmpty())
            LogKeyValue("When", logDateFormat.format(Date(record.timestampMillis)))
        }

        record.stackTrace?.takeIf { it.isNotBlank() }?.let { trace ->
            CodeBlock(
                text = AnnotatedString(trace),
                title = "Stack trace",
                onCopy = { copy("Stack trace", trace) },
                scrollsSideways = true,
            )
        }
    }
}

private fun CrashRecord.tone(): ToneKind = when {
    isSuppressed -> ToneKind.Amber
    isFatal -> ToneKind.Danger
    kind == CrashKind.HANDLED_ERROR -> ToneKind.Accent
    kind == CrashKind.HANG -> ToneKind.Amber
    else -> ToneKind.Violet
}

private fun CrashRecord.symbol(): Symbol = when (kind) {
    CrashKind.HANG -> Symbol.Warning
    else -> Symbol.Error
}
