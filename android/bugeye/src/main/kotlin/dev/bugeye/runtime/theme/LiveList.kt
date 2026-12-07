package dev.bugeye.runtime.theme

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/** Ids already on screen, so only rows that arrive afterwards animate in. */
internal class Arrivals(initial: Collection<Long>) {
    private val seen = HashSet(initial)

    fun isNew(id: Long): Boolean = id !in seen

    fun markSeen(ids: Collection<Long>) {
        seen.addAll(ids)
    }
}

@Composable
internal fun rememberArrivals(ids: List<Long>): Arrivals {
    val arrivals = remember { Arrivals(ids) }
    SideEffect { arrivals.markSeen(ids) }
    return arrivals
}

/** Counts rows that arrived while the user was scrolled away from the top. */
internal class NewRowsTracker(initial: Collection<Long> = emptySet()) {
    private var seen: Set<Long> = initial.toSet()

    /** At the top everything is seen; below it, whatever is not in the seen set is new. */
    fun count(ids: List<Long>, atTop: Boolean): Int {
        if (atTop) {
            seen = ids.toSet()
            return 0
        }
        return ids.count { it !in seen }
    }
}

/** Takes the latest value of a live flow at most about four times a second. */
@Suppress("StateFlowValueCalledInComposition") // only the first value; the rest arrive through the flow
@Composable
internal fun <T> StateFlow<T>.collectCoalesced(): State<T> = produceState(value, this) {
    collect {
        value = it
        delay(BugeyeMotion.LIVE_BATCH_MS)
    }
}

@Composable
internal fun rememberAtTop(state: LazyListState): State<Boolean> =
    remember(state) { derivedStateOf { state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0 } }

/** A row that fades and unfolds in when it is new, and is simply there otherwise. */
@Composable
internal fun ColumnScope.ArrivalRow(id: Long, arrivals: Arrivals, content: @Composable () -> Unit) {
    val reduced = rememberReducedMotion()
    // Rows already on screen skip the unfold's machinery, which a long list would pay for on every row.
    val arriving = remember(id) { !reduced && arrivals.isNew(id) }
    if (!arriving) {
        content()
        return
    }
    val visible = remember(id) { MutableTransitionState(false) }
    visible.targetState = true
    AnimatedVisibility(
        visibleState = visible,
        enter = fadeIn(BugeyeMotion.fadeIn()) + expandVertically(BugeyeMotion.spatial()),
        exit = ExitTransition.None,
    ) { content() }
}

/** The "↑ n new" pill over a list that is scrolled away from the top. */
@Composable
internal fun NewRowsPill(count: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val reduced = rememberReducedMotion()
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        AnimatedVisibility(
            visible = count > 0,
            enter =
                fadeIn(BugeyeMotion.fadeIn()) +
                    if (reduced) EnterTransition.None else slideInVertically(BugeyeMotion.spatial()) { -it },
            exit =
                fadeOut(BugeyeMotion.fadeOut()) +
                    if (reduced) ExitTransition.None else slideOutVertically(BugeyeMotion.spatial()) { -it },
        ) {
            NewRowsLabel(count, onClick)
        }
    }
}

@Composable
internal fun NewRowsLabel(count: Int, onClick: () -> Unit) {
    val colors = BugeyeTheme.colors
    val shape = RoundedCornerShape(BugeyeRadius.pill)
    BugeyeText(
        "↑ ${if (count > 99) "99+" else count} new",
        BugeyeType.labelSmall,
        color = colors.onAccent,
        maxLines = 1,
        modifier = Modifier
            .padding(top = 8.dp)
            .floating(shape)
            .clip(shape)
            .pressable(onClick, role = Role.Button, button = true)
            .background(colors.accent, shape)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}
