package dev.bugeye.runtime.theme

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

private const val EXIT_FADE = 90

/**
 * Shared axis on X: forward slides in from the right by a tenth of the width, back reverses it. With reduced motion
 * it is a plain cross-fade.
 */
internal fun routeTransition(forward: Boolean, reduced: Boolean): ContentTransform {
    val enterFade = fadeIn(tween(BugeyeMotion.BASE - EXIT_FADE, EXIT_FADE, BugeyeMotion.ease))
    val exitFade = fadeOut(tween(EXIT_FADE, easing = BugeyeMotion.easeInOut))
    if (reduced) return fadeIn(BugeyeMotion.fadeIn()) togetherWith fadeOut(BugeyeMotion.fadeOut())
    val sign = if (forward) 1 else -1
    return (
        slideInHorizontally(tween(BugeyeMotion.BASE, easing = BugeyeMotion.ease)) {
            sign * it / 10
        } + enterFade
        ) togetherWith
        (slideOutHorizontally(tween(BugeyeMotion.BASE, easing = BugeyeMotion.ease)) { -sign * it / 10 } + exitFade)
}

/** Content under a segmented control moves a little toward the side the new tab sits on. */
internal fun tabSwap(forward: Boolean, reduced: Boolean): ContentTransform {
    if (reduced) return fadeIn(BugeyeMotion.fadeIn()) togetherWith fadeOut(BugeyeMotion.fadeOut())
    val sign = if (forward) 1 else -1
    return (slideInHorizontally(BugeyeMotion.spatial()) { sign * it / 12 } + fadeIn(BugeyeMotion.fadeIn())) togetherWith
        (slideOutHorizontally(BugeyeMotion.spatial()) { -sign * it / 12 } + fadeOut(BugeyeMotion.fadeOut()))
}

/** A short vertical roll for a value that changes in place; only a fade when motion is reduced. */
internal fun statusRoll(reduced: Boolean): ContentTransform {
    if (reduced) return fadeIn(BugeyeMotion.fadeIn()) togetherWith fadeOut(BugeyeMotion.fadeOut())
    return (slideInVertically(BugeyeMotion.spatial()) { it / 3 } + fadeIn(BugeyeMotion.fadeIn())) togetherWith
        (slideOutVertically(BugeyeMotion.spatial()) { -it / 3 } + fadeOut(BugeyeMotion.fadeOut()))
}

/** The body of a segmented control: swaps with a direction-aware slide and a fade. */
@Composable
internal fun TabContent(selected: Int, modifier: Modifier = Modifier, content: @Composable ColumnScope.(Int) -> Unit) {
    val reduced = rememberReducedMotion()
    AnimatedContent(
        targetState = selected,
        modifier = modifier,
        transitionSpec = { tabSwap(forward = targetState >= initialState, reduced) },
        label = "tabContent",
    ) { tab ->
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { content(tab) }
    }
}
