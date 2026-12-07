package dev.bugeye.runtime.events

import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.rememberLazyListState
import dev.bugeye.runtime.theme.NewRowsPill
import dev.bugeye.runtime.theme.NewRowsTracker
import dev.bugeye.runtime.theme.rememberAtTop
import dev.bugeye.runtime.theme.ArrivalRow
import dev.bugeye.runtime.theme.rememberArrivals
import dev.bugeye.runtime.theme.collectCoalesced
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.bugeye.Bugeye
import dev.bugeye.events.EventDelivery
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.core.counted
import dev.bugeye.runtime.mocking.masked
import dev.bugeye.runtime.persist.SpecJson
import dev.bugeye.runtime.storage.WipeDataButton
import dev.bugeye.runtime.theme.BugeyeButton
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.ButtonSize
import dev.bugeye.runtime.theme.ButtonStyle
import dev.bugeye.runtime.theme.Callout
import dev.bugeye.runtime.theme.Card
import dev.bugeye.runtime.theme.CopyButton
import dev.bugeye.runtime.theme.Divider
import dev.bugeye.runtime.theme.EmptyState
import dev.bugeye.runtime.theme.InfoCard
import dev.bugeye.runtime.theme.InfoRow
import dev.bugeye.runtime.theme.ListCard
import dev.bugeye.runtime.theme.ListRow
import dev.bugeye.runtime.theme.SearchField
import dev.bugeye.runtime.theme.SectionHeader
import dev.bugeye.runtime.theme.Symbol
import dev.bugeye.runtime.theme.Tag
import dev.bugeye.runtime.theme.ToneKind
import dev.bugeye.runtime.theme.rememberCopier
import dev.bugeye.runtime.theme.tnum
import dev.bugeye.runtime.json.JsonText
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONObject

internal const val LOG_PAGE_SIZE = 40

@Composable
internal fun EventsList(onSelect: (Long) -> Unit, onOpenGlobalProperties: () -> Unit) {
    val store = BugeyeHub.instance?.eventLog
    if (store == null) {
        LogEmptyState("Bugeye not running", "The controller did not register.")
        return
    }

    val events by store.events.collectCoalesced()
    // store != null implies the controller is registered, so instance is non-null here.
    val superProperties by BugeyeHub.instance!!.globalProperties.properties.collectAsState()
    var query by remember { mutableStateOf("") }
    var visibleCount by remember { mutableIntStateOf(LOG_PAGE_SIZE) }

    val filtered = remember(events, query) {
        if (query.isBlank()) {
            events
        } else {
            events.filter { it.matches(query) }
        }
    }

    val listState = rememberLazyListState()
    val arrivals = rememberArrivals(events.map { it.id })
    val atTop by rememberAtTop(listState)
    val tracker = remember(query) { NewRowsTracker(filtered.map { it.id }) }
    val newCount = tracker.count(filtered.map { it.id }, atTop)
    val scope = rememberCoroutineScope()

    Column(modifier = Modifier.fillMaxSize()) {
        LogSearchField(query) {
            query = it
            visibleCount = LOG_PAGE_SIZE
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BugeyeText(
                "${filtered.size} of ${counted(events.size, "event")}",
                BugeyeType.supporting.tnum,
                color = LogOnSurfaceMuted,
                modifier = Modifier.weight(1f),
            )
            WipeDataButton(
                dialogTitle = "Clear analytics events?",
                dialogText = "Discards all ${events.size} captured events.",
                onConfirm = {
                    store.clear()
                    visibleCount = LOG_PAGE_SIZE
                },
            )
        }

        Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "globals") {
                GlobalPropertiesCard(count = superProperties.size, onClick = onOpenGlobalProperties)
            }
            if (filtered.isEmpty()) {
                item(key = "empty") { LogEmptyState("No analytics events", "Use the app and they will appear here.") }
            } else {
                item(key = "events") {
                    val shown = filtered.take(visibleCount)
                    ListCard {
                        shown.forEachIndexed { index, event ->
                            key(event.id) {
                                ArrivalRow(event.id, arrivals) {
                                    EventRow(event, divider = index < shown.lastIndex) { onSelect(event.id) }
                                }
                            }
                        }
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
        NewRowsPill(newCount, onClick = { scope.launch { listState.animateScrollToItem(0) } })
        }
    }
}

@Composable
private fun EventRow(event: EventEntry, divider: Boolean, onClick: () -> Unit) {
    val colors = BugeyeTheme.colors
    ListRow(
        title = event.name,
        subtitle = buildString {
            append(logTimeFormat.format(Date(event.timestampMillis)))
            if (event.deliveries.isNotEmpty()) append(" · " + event.deliveries.joinToString(", ") { it.destination })
            append(" · ${counted(event.properties.size, "prop")}")
        },
        leading = { Tag(event.category ?: "Event", colors.tagAccent) },
        trailing = if (event.droppedKeys.isNotEmpty()) {
            (
                {
                    Tag("${event.droppedKeys.size} dropped", colors.tagYellow)
                }
                )
        } else {
            null
        },
        chevron = false,
        divider = divider,
        onClick = onClick,
    )
}

@Composable
internal fun EventDetailScreen(eventId: Long) {
    val event = remember(eventId) {
        BugeyeHub.instance?.eventLog?.findById(eventId)
    }
    if (event == null) {
        LogEmptyState("Event no longer available", "It aged out of the buffer.")
        return
    }

    val copy = rememberCopier()
    val colors = BugeyeTheme.colors

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(
            rememberScrollState(),
        ).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Card(padding = 14.dp) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    BugeyeText(event.name, BugeyeType.titleLarge)
                    BugeyeText(
                        "${event.category ?: "Event"} · ${event.source}",
                        BugeyeType.supporting,
                        color = LogOnSurfaceMuted,
                    )
                    BugeyeText(
                        logDateFormat.format(Date(event.timestampMillis)),
                        BugeyeType.supporting.tnum,
                        color = LogOnSurfaceMuted,
                    )
                }
                CopyButton(copy.copied != null, label = "Copy JSON") { copy("Event JSON", event.toShareableJson()) }
            }
        }
        Callout(
            symbol = Symbol.Info,
            tone = ToneKind.Blue,
            title = "Global properties",
            message = "Properties your SDK merges onto every event after capture are not shown here. " +
                "See Global properties on the Events list.",
        )

        LogSection("Properties (${event.properties.size})") {
            if (event.properties.isEmpty()) {
                BugeyeText(
                    "None",
                    BugeyeType.supporting,
                    color = LogOnSurfaceMuted,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else {
                event.properties.forEach { (k, v) -> LogTypedValue(k, v) }
            }
        }

        if (event.meta.isNotEmpty()) {
            LogSection("Meta (${event.meta.size})") {
                event.meta.forEach { (k, v) -> LogTypedValue(k, v) }
            }
        }

        event.deliveries.forEach { delivery ->
            LogSection(delivery.destination) {
                LogKeyValue("Status", deliveryLabel(delivery.status))
                delivery.sentName?.let { LogKeyValue("Sent as", it) }
                delivery.sentProperties?.let { sent ->
                    LogKeyValue("Properties sent", "${sent.size}")
                    sent.forEach { (k, v) -> LogTypedValue(k, v) }
                }
                if (delivery.droppedKeys.isNotEmpty()) {
                    LogKeyValue("Dropped", delivery.droppedKeys.joinToString(", "))
                }
                delivery.notes.forEach {
                    BugeyeText(
                        it,
                        BugeyeType.supporting,
                        color = colors.warningText,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
            }
        }
    }
}

private fun deliveryLabel(status: EventDelivery.Status): String = when (status) {
    EventDelivery.Status.SENT -> "Sent"
    EventDelivery.Status.SENT_WITH_CHANGES -> "Sent with changes"
    EventDelivery.Status.NOT_SENT -> "Not sent"
}

@Composable
internal fun LogSearchField(query: String, onChange: (String) -> Unit) {
    SearchField(
        value = query,
        onValueChange = onChange,
        placeholder = "Search",
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
    )
}

@Composable
internal fun LogSection(title: String, action: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(title = title, trailing = action)
        InfoCard { content() }
    }
}

@Composable
internal fun LogActionButton(text: String, onClick: () -> Unit) {
    BugeyeButton(text, onClick, style = ButtonStyle.Ghost, size = ButtonSize.Small)
}

@Composable
internal fun LogKeyValue(key: String, value: String) {
    InfoRow(key, value)
}

/** A property with its type badge, as Preferences shows. */
@Composable
internal fun LogTypedValue(key: String, value: JsonValue) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BugeyeText(key, BugeyeType.supportingStrong, modifier = Modifier.weight(1f, fill = false))
                Tag(value.typeName, BugeyeTheme.colors.tagNeutral)
            }
            JsonText(value.displayText().ifEmpty { "\"\"" }, well = false)
        }
        Divider()
    }
}

@Composable
internal fun LogEmptyState(title: String, detail: String) {
    EmptyState(Symbol.Analytics, title, detail)
}

internal fun EventEntry.toShareableJson(): String = SpecJson.text(toSpecJson(masked = true), 2)

internal fun Map<String, JsonValue>.toShareableJson(): String = JSONObject().also { out ->
    EventProperties.mask(this).toSortedMap().forEach { (key, value) -> out.put(key, value.toJson()) }
}.let { SpecJson.text(it, 2) }

internal val logTimeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
internal val logDateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

internal val LogCard: Color get() = BugeyeTheme.colors.surface
internal val LogOnSurface: Color get() = BugeyeTheme.colors.textPrimary
internal val LogOnSurfaceMuted: Color get() = BugeyeTheme.colors.textSecondary
internal val LogAccent: Color get() = BugeyeTheme.colors.accentText
internal val LogSuccess: Color get() = BugeyeTheme.colors.successText
internal val LogWarning: Color get() = BugeyeTheme.colors.warningText
internal val LogError: Color get() = BugeyeTheme.colors.dangerText
