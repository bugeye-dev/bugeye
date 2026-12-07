package dev.bugeye.runtime.json

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.Icon
import dev.bugeye.runtime.theme.SearchField
import dev.bugeye.runtime.theme.Symbol
import dev.bugeye.runtime.theme.tnum
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

/** Find in body: the query as typed, and the matches for the last query searched. */
@Stable
internal class FindState {
    var query by mutableStateOf("")

    var matches by mutableStateOf(JsonMatches.NONE)
        private set

    /** The query [matches] belong to; behind [query] while the debounce runs. */
    var searched by mutableStateOf("")
        private set

    var current by mutableIntStateOf(0)
        private set

    /** Bumped by every step and every new result, so the list follows even onto the same match. */
    var moves by mutableIntStateOf(0)
        private set

    fun next() = step(1)

    fun previous() = step(-1)

    private fun step(by: Int) {
        val count = matches.count
        if (count == 0) return
        current = (current + by + count) % count
        moves++
    }

    /** Keeps the place: the new current match is the first at or after the old one; [follow] scrolls to it. */
    fun publish(result: JsonMatches, query: String, follow: Boolean = true) {
        val anchor = if (current < matches.count) matches.start(current) else 0
        var index = 0
        while (index < result.count && result.start(index) < anchor) index++
        matches = result
        searched = query
        current = if (index < result.count) index else 0
        if (follow) moves++
    }
}

/** Searches [document] as [state]'s query changes: a small one at once, a big one debounced and off the main thread. */
@Composable
internal fun FindEffect(state: FindState, document: JsonDocument?) {
    LaunchedEffect(state, document) {
        if (document == null) return@LaunchedEffect
        snapshotFlow { state.query }.collectLatest { query ->
            if (query.isBlank()) {
                state.publish(JsonMatches.NONE, query)
                return@collectLatest
            }
            if (document.text.length < SYNC_FIND_CHARS) {
                state.publish(JsonSearch.find(document, query), query)
                return@collectLatest
            }
            delay(FIND_DEBOUNCE_MS)
            state.publish(withContext(Dispatchers.Default) { JsonSearch.find(document, query) }, query)
        }
    }
}

/** The find field with its "3 of 12" counter and the up and down steps; Return steps down. */
@Composable
internal fun FindBar(state: FindState, modifier: Modifier = Modifier, placeholder: String = "Find in body") {
    val colors = BugeyeTheme.colors
    val count = state.matches.count
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        SearchField(
            value = state.query,
            onValueChange = { state.query = it },
            placeholder = placeholder,
            modifier = Modifier.weight(1f),
            onSearch = state::next,
            trailing = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    findCounter(state)?.let { (label, none) ->
                        BugeyeText(
                            label,
                            BugeyeType.supportingStrong.tnum,
                            color = if (none) colors.warningText else colors.textSecondary,
                            maxLines = 1,
                        )
                    }
                    if (state.query.isNotEmpty()) {
                        StepButton(Symbol.Close, "Clear search", enabled = true, iconSize = 16) { state.query = "" }
                    } else {
                        Box(Modifier.size(12.dp))
                    }
                }
            },
        )
        StepButton(Symbol.ExpandMore, "Previous match", enabled = count > 0, flipped = true, onClick = state::previous)
        StepButton(Symbol.ExpandMore, "Next match", enabled = count > 0, onClick = state::next)
    }
}

/** "3 of 12", "1 of 10,000+" or "No matches"; the last result stays up while the next search runs. */
internal fun findCounter(state: FindState): Pair<String, Boolean>? {
    if (state.query.isBlank() || state.searched.isBlank()) return null
    val matches = state.matches
    if (matches.count == 0) return "No matches" to true
    val total = String.format(Locale.US, "%,d", matches.count) + if (matches.capped) "+" else ""
    return "${state.current + 1} of $total" to false
}

@Composable
private fun StepButton(
    symbol: Symbol,
    description: String,
    enabled: Boolean,
    flipped: Boolean = false,
    iconSize: Int = 22,
    onClick: () -> Unit,
) {
    val colors = BugeyeTheme.colors
    Box(
        modifier = Modifier
            .size(40.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            symbol,
            if (enabled) colors.textSecondary else colors.textTertiary,
            modifier = if (flipped) Modifier.graphicsLayer { rotationZ = 180f } else Modifier,
            size = iconSize.dp,
        )
    }
}

internal const val FIND_DEBOUNCE_MS = 120L

/** Below this a search fits in a frame, so it runs as you type, without the debounce. */
internal const val SYNC_FIND_CHARS = 50_000
