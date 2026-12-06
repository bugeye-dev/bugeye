package dev.bugeye.runtime.network

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.bugeye.mocking.MockAction
import dev.bugeye.network.HttpExchange
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.core.counted
import dev.bugeye.runtime.export.ExportActions
import dev.bugeye.runtime.repeats.RepeatCallsContent
import dev.bugeye.runtime.storage.WipeDataButton
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.CaptionText
import dev.bugeye.runtime.theme.HGap
import dev.bugeye.runtime.theme.PillTabRow
import dev.bugeye.runtime.theme.SearchBarShape
import dev.bugeye.runtime.theme.SubtitleText
import dev.bugeye.runtime.theme.VGap
import java.util.Date
import kotlinx.coroutines.launch

private const val LIST_PAGE_SIZE = 40

@Composable
internal fun TrafficListScreen(onSelect: (Long) -> Unit) {
    val store = BugeyeHub.instance?.traffic
    if (store == null) {
        EmptyState(title = "Bugeye not running", detail = "The controller did not register.")
        return
    }

    val exchanges by store.exchanges.collectAsState()
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    Column(modifier = Modifier.fillMaxSize()) {
        PillTabRow(
            tabs = listOf("All calls", "Repeats"),
            selectedIndex = selectedTab,
            onSelect = { selectedTab = it },
        )
        when (selectedTab) {
            0 -> TrafficContent(exchanges = exchanges, store = store, onSelect = onSelect)
            else -> RepeatCallsContent(exchanges = exchanges, onSelect = onSelect)
        }
    }
}

@Composable
private fun TrafficContent(exchanges: List<HttpExchange>, store: TrafficLog, onSelect: (Long) -> Unit) {
    var query by remember { mutableStateOf("") }
    var visibleCount by remember { mutableIntStateOf(LIST_PAGE_SIZE) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exportMenuOpen by remember { mutableStateOf(false) }
    var exportError by remember { mutableStateOf<String?>(null) }

    val filtered = remember(exchanges, query) {
        exchanges.filter { it.matchesQuery(query) }
    }
    val shown = remember(filtered, visibleCount) { filtered.take(visibleCount) }
    fun export(calls: List<HttpExchange>) {
        exportMenuOpen = false
        exportError = null
        scope.launch { exportError = ExportActions.shareHar(context, calls) }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = {
                query = it
                visibleCount = LIST_PAGE_SIZE
            },
            singleLine = true,
            shape = SearchBarShape,
            placeholder = {
                CaptionText(text = "Search path, method, host or status", color = OnSurfaceMutedColor)
            },
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = OnSurfaceColor,
                unfocusedTextColor = OnSurfaceColor,
                cursorColor = BugeyeTheme.colors.accentText,
                focusedBorderColor = BugeyeTheme.colors.accentText,
                unfocusedBorderColor = BugeyeTheme.colors.border,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        )

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CaptionText(
                text = "${filtered.size} of ${counted(exchanges.size, "call")}",
                color = OnSurfaceMutedColor,
                modifier = Modifier.weight(1f),
            )
            Box {
                // A choice only exists when a search narrows the list; otherwise export at once.
                val narrowed = filtered.size != exchanges.size
                TextButton(
                    onClick = { if (narrowed) exportMenuOpen = true else export(exchanges) },
                    enabled = exchanges.isNotEmpty(),
                ) {
                    CaptionText(text = "Export HAR", color = AccentColor)
                }
                DropdownMenu(
                    expanded = exportMenuOpen,
                    onDismissRequest = { exportMenuOpen = false },
                    containerColor = BugeyeTheme.colors.surface,
                ) {
                    if (filtered.isNotEmpty()) {
                        DropdownMenuItem(
                            text = {
                                CaptionText(
                                    text = "Export ${counted(filtered.size, "filtered call")}",
                                    color = OnSurfaceColor,
                                )
                            },
                            onClick = { export(filtered) },
                        )
                    }
                    DropdownMenuItem(
                        text = {
                            CaptionText(text = "Export all ${counted(exchanges.size, "call")}", color = OnSurfaceColor)
                        },
                        onClick = { export(exchanges) },
                    )
                }
            }
            WipeDataButton(
                dialogTitle = "Clear captured calls?",
                dialogText = "Discards all ${counted(exchanges.size, "call")} in the buffer. " +
                    "Mock rules are kept.",
                onConfirm = {
                    store.clear()
                    visibleCount = LIST_PAGE_SIZE
                },
            )
        }

        exportError?.let {
            CaptionText(text = it, color = ErrorColor, modifier = Modifier.padding(horizontal = 20.dp))
        }

        if (filtered.isEmpty()) {
            EmptyState(
                title = if (exchanges.isEmpty()) "No calls captured yet" else "No matches",
                detail = if (exchanges.isEmpty()) {
                    "Use the app and they will appear here."
                } else {
                    "Nothing matches \"$query\"."
                },
            )
            return
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(shown, key = { it.id }) { exchange ->
                ExchangeRow(exchange) { onSelect(exchange.id) }
            }
            if (visibleCount < filtered.size) {
                item(key = "load_more") {
                    TextButton(onClick = { visibleCount += LIST_PAGE_SIZE }) {
                        CaptionText(
                            text = "Load ${minOf(LIST_PAGE_SIZE, filtered.size - visibleCount)} more",
                            color = AccentColor,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ExchangeRow(exchange: HttpExchange, onClick: () -> Unit) {
    val statusColor = exchange.statusColor()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SubtitleText(
                text = exchange.statusLabel(),
                color = statusColor,
            )
            HGap.W8()
            SubtitleText(text = exchange.method, color = OnSurfaceColor)
            HGap.W8()
            CaptionText(
                text = exchange.path,
                color = OnSurfaceColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        VGap.H4()
        CaptionText(
            text = exchange.host,
            color = OnSurfaceMutedColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        VGap.H2()
        CaptionText(
            text = buildString {
                append(timeFormat.format(Date(exchange.startedAtMillis)))
                append("  ·  ${exchange.durationMillis} ms")
                if (exchange.state == HttpExchange.State.IN_FLIGHT) append("  ·  IN FLIGHT")
                if (exchange.redirectHop) append("  ·  REDIRECT")
                exchange.mock?.let {
                    append(
                        if (it.action ==
                            MockAction.PASSTHROUGH
                        ) {
                            "  ·  MOCK (PASSTHROUGH)"
                        } else {
                            "  ·  MOCKED"
                        },
                    )
                }
            },
            color = OnSurfaceMutedColor,
        )
    }
}
