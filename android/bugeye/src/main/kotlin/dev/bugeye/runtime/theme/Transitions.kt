package dev.bugeye.runtime.theme

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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

/**
 * The system back gesture: the screen on top shrinks and is gone by about a third of the way, and
 * the one beneath settles in from slightly larger. Reduced motion keeps only the fades.
 */
internal fun backGestureTransition(reduced: Boolean): ContentTransform {
    val total = BugeyeMotion.BASE
    val gone = total * 35 / 100
    val glide = CubicBezierEasing(0f, 0f, 0f, 1f)
    val fadeOut = fadeOut(tween(gone, easing = LinearEasing))
    val fadeIn = fadeIn(tween(total - gone, gone, LinearEasing))
    if (reduced) return fadeIn togetherWith fadeOut
    return (fadeIn + scaleIn(tween(total, easing = glide), initialScale = 1.1f)) togetherWith
        (fadeOut + scaleOut(tween(total, easing = glide), targetScale = 0.9f))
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
