package dev.bugeye.runtime.repeats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.bugeye.network.HttpExchange
import dev.bugeye.runtime.core.counted
import dev.bugeye.runtime.core.formatDuration
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.DisclosureChevron
import dev.bugeye.runtime.theme.EmptyState
import dev.bugeye.runtime.theme.Icon
import dev.bugeye.runtime.theme.IconTile
import dev.bugeye.runtime.theme.ListCard
import dev.bugeye.runtime.theme.ListRow
import dev.bugeye.runtime.theme.Symbol
import dev.bugeye.runtime.theme.Tag
import dev.bugeye.runtime.theme.ToneKind
import dev.bugeye.runtime.theme.Unfold
import dev.bugeye.runtime.theme.tnum
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun RepeatCallsContent(exchanges: List<HttpExchange>, onSelect: (Long) -> Unit) {
    val groups = remember(exchanges) { exchanges.findRepeatGroups() }

    if (groups.isEmpty()) {
        EmptyState(
            symbol = Symbol.Repeat,
            title = "No duplicates detected",
            message = "Every captured call so far hit a distinct endpoint.",
        )
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(groups, key = { it.key }) { group ->
            RepeatGroupCard(group = group, onSelect = onSelect)
        }
    }
}

@Composable
private fun RepeatGroupCard(group: RepeatCallGroup, onSelect: (Long) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val colors = BugeyeTheme.colors

    ListCard {
        ListRow(
            title = group.path,
            subtitle = group.method + " · " + counted(group.calls.size, "call"),
            leading = {
                if (group.isBurst) Tag("Burst", colors.tagYellow) else IconTile(Symbol.Repeat, ToneKind.Amber)
            },
            trailing = {
                DisclosureChevron(expanded, colors.textTertiary)
            },
            chevron = false,
            divider = expanded,
            onClick = { expanded = !expanded },
        )
        Unfold(expanded, group.calls.size) {
            Column {
                group.calls.forEachIndexed { i, call ->
                    ListRow(
                        title = timeFormat.format(Date(call.startedAtMillis)),
                        trailing = {
                            BugeyeText(
                                formatDuration(call.durationMillis),
                                BugeyeType.supporting.tnum,
                                color = colors.textSecondary,
                            )
                        },
                        chevron = false,
                        divider = i < group.calls.lastIndex,
                        onClick = { onSelect(call.id) },
                    )
                }
            }
        }
    }
}

private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
