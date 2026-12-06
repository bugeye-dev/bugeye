package dev.bugeye.runtime.theme

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** More children than this open without animation, since unfolding a long list janks the host. */
internal const val UNFOLD_LIMIT = 50

/** Whether a disclosure with [children] rows should animate at all. */
internal fun unfoldsAnimated(children: Int, reduced: Boolean): Boolean = !reduced && children <= UNFOLD_LIMIT

/** A right chevron that turns a quarter turn when [open]. */
@Composable
internal fun DisclosureChevron(open: Boolean, tint: Color, modifier: Modifier = Modifier, size: Dp = 17.dp) {
    val reduced = rememberReducedMotion()
    val angle by animateFloatAsState(
        if (open) 90f else 0f,
        if (reduced) snap() else BugeyeMotion.effects(),
        label = "chevron",
    )
    Icon(Symbol.ChevronRight, tint, modifier.graphicsLayer { rotationZ = angle }, size)
}

/** Children that unfold on spatial and fade in; instant past [UNFOLD_LIMIT] children or with reduced motion. */
@Composable
internal fun ColumnScope.Unfold(open: Boolean, children: Int = 0, content: @Composable () -> Unit) {
    val animated = unfoldsAnimated(children, rememberReducedMotion())
    AnimatedVisibility(
        visible = open,
        enter = if (animated) {
            expandVertically(
                BugeyeMotion.spatial(),
            ) + fadeIn(BugeyeMotion.fadeIn())
        } else {
            EnterTransition.None
        },
        exit = if (animated) {
            shrinkVertically(
                BugeyeMotion.spatial(),
            ) + fadeOut(BugeyeMotion.fadeOut())
        } else {
            ExitTransition.None
        },
    ) { content() }
}
