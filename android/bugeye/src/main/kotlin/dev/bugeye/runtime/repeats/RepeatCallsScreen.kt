package dev.bugeye.runtime.repeats

import androidx.compose.animation.animateContentSize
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.bugeye.network.HttpExchange
import dev.bugeye.runtime.theme.BodyText
import dev.bugeye.runtime.theme.CaptionText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.HGap
import dev.bugeye.runtime.theme.SubtitleText
import dev.bugeye.runtime.theme.VGap
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Endpoints hit 2+ times in the current session's capture buffer, grouped so a recomposition loop
 * or missing debounce (calls fired within [BURST_WINDOW_MILLIS] of each other, see
 * [findRepeatGroups]) stands out from ordinary repeat traffic like polling.
 */
@Composable
internal fun RepeatCallsContent(
    exchanges: List<HttpExchange>,
    onSelect: (Long) -> Unit,
) {
    val groups = remember(exchanges) { exchanges.findRepeatGroups() }

    if (groups.isEmpty()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BodyText(text = "No duplicates detected", color = DcOnSurface)
            VGap.H8()
            CaptionText(
                text = "Every captured call so far hit a distinct endpoint.",
                color = DcOnSurfaceMuted,
            )
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(groups, key = { it.key }) { group ->
            RepeatGroupCard(group = group, onSelect = onSelect)
        }
    }
}

@Composable
private fun RepeatGroupCard(group: RepeatCallGroup, onSelect: (Long) -> Unit) {
    var expanded by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize()
            .clickable { expanded = !expanded },
        shape = RoundedCornerShape(12.dp),
        color = DcCard,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SubtitleText(text = group.method, color = DcOnSurface)
                        HGap.W8()
                        CaptionText(
                            text = group.path,
                            color = DcOnSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    VGap.H4()
                    CaptionText(
                        text = "${group.calls.size} calls" + if (group.isBurst) "  ·  BURST" else "",
                        color = if (group.isBurst) DcWarning else DcOnSurfaceMuted,
                    )
                }
                BodyText(text = if (expanded) "▴" else "▾", color = DcOnSurfaceMuted)
            }

            if (expanded) {
                VGap.H12()
                group.calls.forEach { call ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(call.id) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CaptionText(
                            text = timeFormat.format(Date(call.startedAtMillis)),
                            color = DcOnSurfaceMuted,
                            modifier = Modifier.weight(1f),
                        )
                        CaptionText(text = "${call.durationMillis} ms", color = DcOnSurface)
                    }
                }
            }
        }
    }
}

private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

private val DcCard: Color get() = BugeyeTheme.surfaceRaised
private val DcOnSurface: Color get() = BugeyeTheme.textPrimary
private val DcOnSurfaceMuted: Color get() = BugeyeTheme.textSecondary
private val DcWarning: Color get() = BugeyeTheme.warning