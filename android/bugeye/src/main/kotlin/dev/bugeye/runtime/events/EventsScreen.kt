package dev.bugeye.runtime.events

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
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
import dev.bugeye.events.EventDelivery
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.core.counted
import dev.bugeye.runtime.persist.SpecJson
import dev.bugeye.runtime.storage.WipeDataButton
import dev.bugeye.runtime.theme.BodyText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.CaptionText
import dev.bugeye.runtime.theme.HGap
import dev.bugeye.runtime.theme.MicroText
import dev.bugeye.runtime.theme.SearchBarShape
import dev.bugeye.runtime.theme.SubtitleText
import dev.bugeye.runtime.theme.TitleText
import dev.bugeye.runtime.theme.VGap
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

    val events by store.events.collectAsState()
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
                text = "${filtered.size} of ${counted(events.size, "event")}",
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

        GlobalPropertiesCard(count = superProperties.size, onClick = onOpenGlobalProperties)

        if (filtered.isEmpty()) {
            LogEmptyState("No analytics events", "Use the app and they will appear here.")
            return
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(filtered.take(visibleCount), key = { it.id }) { event ->
                EventRow(event) { onSelect(event.id) }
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
private fun EventRow(event: EventEntry, onClick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SubtitleText(text = event.category?.uppercase() ?: "EVENT", color = LogAccent)
            HGap.W8()
            SubtitleText(
                text = event.name,
                color = LogOnSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        VGap.H4()
        CaptionText(
            text = buildString {
                append(logTimeFormat.format(Date(event.timestampMillis)))
                if (event.deliveries.isNotEmpty()) {
                    val destinations = event.deliveries.joinToString(", ") { it.destination }
                    append("  →  $destinations")
                }
                append("  ·  ${counted(event.properties.size, "prop")}")
                if (event.droppedKeys.isNotEmpty()) append("  ·  ${event.droppedKeys.size} dropped")
            },
            color = if (event.droppedKeys.isNotEmpty()) LogWarning else LogOnSurfaceMuted,
        )
    }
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

    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TitleText(
                text = event.name,
                color = LogOnSurface,
                modifier = Modifier.weight(1f),
            )
            LogActionButton("Copy JSON") {
                clipboard.setText(AnnotatedString(event.toShareableJson()))
                Toast.makeText(context, "Event JSON copied", Toast.LENGTH_SHORT).show()
            }
        }
        VGap.H4()
        CaptionText(
            text = "${event.category?.uppercase() ?: "EVENT"}  ·  ${event.source}",
            color = LogOnSurfaceMuted,
        )
        CaptionText(text = logDateFormat.format(Date(event.timestampMillis)), color = LogOnSurfaceMuted)
        VGap.H8()
        CaptionText(
            text = "Global properties your SDK merges onto every event after capture are not " +
                "shown here. See the Global properties card on the Events list.",
            color = LogOnSurfaceMuted,
        )
        VGap.H16()

        LogSection("Properties (${event.properties.size})") {
            if (event.properties.isEmpty()) {
                CaptionText(text = "None", color = LogOnSurfaceMuted)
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
                delivery.notes.forEach { CaptionText(text = it, color = LogWarning) }
            }
        }
        VGap.H24()
    }
}

private fun deliveryLabel(status: EventDelivery.Status): String = when (status) {
    EventDelivery.Status.SENT -> "Sent"
    EventDelivery.Status.SENT_WITH_CHANGES -> "Sent with changes"
    EventDelivery.Status.NOT_SENT -> "Not sent"
}

@Composable
internal fun LogSearchField(query: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = onChange,
        singleLine = true,
        shape = SearchBarShape,
        placeholder = { CaptionText(text = "Search", color = LogOnSurfaceMuted) },
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = LogOnSurface,
            unfocusedTextColor = LogOnSurface,
            cursorColor = BugeyeTheme.colors.accentText,
            focusedBorderColor = BugeyeTheme.colors.accentText,
            unfocusedBorderColor = BugeyeTheme.colors.border,
        ),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
internal fun LogSection(title: String, action: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
    VGap.H16()
    Row(verticalAlignment = Alignment.CenterVertically) {
        SubtitleText(text = title, color = LogAccent, modifier = Modifier.weight(1f))
        action?.invoke()
    }
    VGap.H8()
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = LogCard,
    ) {
        Column(modifier = Modifier.padding(12.dp)) { content() }
    }
}

@Composable
internal fun LogActionButton(text: String, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        CaptionText(text = text, color = LogAccent)
    }
}

@Composable
internal fun LogKeyValue(key: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        CaptionText(text = key, color = LogOnSurfaceMuted, modifier = Modifier.weight(0.4f))
        CaptionText(text = value, color = LogOnSurface, modifier = Modifier.weight(0.6f))
    }
}

/** A property with its type badge, as Preferences shows. */
@Composable
internal fun LogTypedValue(key: String, value: JsonValue) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CaptionText(text = key, color = LogAccent, modifier = Modifier.weight(1f, fill = false))
            HGap.W8()
            MicroText(text = value.typeName, color = LogOnSurfaceMuted)
        }
        CaptionText(text = value.displayText().ifEmpty { "\"\"" }, color = LogOnSurface)
    }
}

@Composable
internal fun LogEmptyState(title: String, detail: String) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TitleText(text = title, color = LogOnSurface)
        VGap.H8()
        BodyText(text = detail, color = LogOnSurfaceMuted)
    }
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
