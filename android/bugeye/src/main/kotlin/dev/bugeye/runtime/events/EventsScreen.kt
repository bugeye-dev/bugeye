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
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.storage.WipeDataButton
import dev.bugeye.runtime.theme.BodyText
import dev.bugeye.runtime.theme.CaptionText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.HGap
import dev.bugeye.runtime.theme.SearchBarShape
import dev.bugeye.runtime.theme.SubtitleText
import dev.bugeye.runtime.theme.TitleText
import dev.bugeye.runtime.theme.VGap
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import dev.bugeye.events.EventEntry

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
            events.filter {
                it.declaredName.contains(query, true) ||
                    it.sentName.contains(query, true) ||
                    (it.category?.contains(query, true) == true) ||
                    it.destinations.any { d -> d.contains(query, true) }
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
                text = "${filtered.size} of ${events.size} events",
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
                text = event.sentName,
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
                append("  →  ${event.destinations.joinToString(", ")}")
                append("  ·  ${event.sentProperties.size} props")
                if (event.droppedProperties.isNotEmpty()) {
                    append("  ·  ${event.droppedProperties.size} dropped")
                }
            },
            color = if (event.droppedProperties.isNotEmpty()) LogWarning else LogOnSurfaceMuted,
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
                text = event.sentName,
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
            text = "${event.category?.uppercase() ?: "EVENT"}  ·  ${event.destinations.joinToString(", ")}",
            color = LogOnSurfaceMuted,
        )
        CaptionText(
            text = "Note: global properties your SDK merges onto every event after capture are not " +
                "shown here — see the Global properties card on the Events list.",
            color = LogOnSurfaceMuted,
        )
        VGap.H16()

        LogSection("What was sent") {
            LogKeyValue("Sent name", event.sentName)
            if (event.wasRenamed) {
                LogKeyValue("Declared as", event.declaredName)
                CaptionText(
                    text = "Renamed before sending.",
                    color = LogWarning,
                )
            }
            event.category?.let { LogKeyValue("Category", it) }
            LogKeyValue("Destinations", event.destinations.joinToString(", "))
        }

        LogSection("Properties sent (${event.sentProperties.size})") {
            if (event.sentProperties.isEmpty()) {
                CaptionText(text = "None", color = LogOnSurfaceMuted)
            } else {
                event.sentProperties.forEach { (k, v) -> LogKeyValue(k, v) }
            }
        }

        if (event.droppedProperties.isNotEmpty()) {
            LogSection("Dropped before sending (${event.droppedProperties.size})") {
                CaptionText(
                    text = "Declared at the call site but filtered out before reaching the SDK.",
                    color = LogWarning,
                )
                VGap.H8()
                event.droppedProperties.forEach { key ->
                    LogKeyValue(key, event.declaredProperties[key].orEmpty())
                }
            }
        }

        LogSection("Properties declared (${event.declaredProperties.size})") {
            event.declaredProperties.forEach { (k, v) -> LogKeyValue(k, v) }
        }
        VGap.H24()
    }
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
            cursorColor = BugeyeTheme.accent,
            focusedBorderColor = BugeyeTheme.accent,
            unfocusedBorderColor = BugeyeTheme.accent,
        ),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
internal fun LogSection(
    title: String,
    action: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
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

/** A self-contained JSON dump of one captured event, for pasting into a bug report / chat. */
internal fun EventEntry.toShareableJson(): String = JSONObject().apply {
        put("declaredName", declaredName)
    put("sentName", sentName)
    put("wasRenamed", wasRenamed)
    category?.let { put("category", it) }
    put("destinations", JSONArray(destinations))
    put("when", logDateFormat.format(Date(timestampMillis)))
    put("sentProperties", JSONObject(sentProperties.toMap()))
    put("declaredProperties", JSONObject(declaredProperties.toMap()))
    put("droppedProperties", JSONArray(droppedProperties))
}.toString(2)

/** A JSON dump of the registered global properties, for pasting into a bug report / chat. */
internal fun Map<String, String>.toShareableJson(): String =
    JSONObject(this.toSortedMap().toMap()).toString(2)

internal val logTimeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
internal val logDateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

internal val LogCard: Color get() = BugeyeTheme.surfaceRaised
internal val LogOnSurface: Color get() = BugeyeTheme.textPrimary
internal val LogOnSurfaceMuted: Color get() = BugeyeTheme.textSecondary
internal val LogAccent: Color get() = BugeyeTheme.accent
internal val LogSuccess: Color get() = BugeyeTheme.success
internal val LogWarning: Color get() = BugeyeTheme.warning
internal val LogError: Color get() = BugeyeTheme.error
