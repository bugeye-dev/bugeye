package dev.bugeye.runtime.theme

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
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
 * The system back gesture, which [BackGestureFrame] draws: the screen on top shrinks while the one beneath stays put.
 * The top screen only fades at the very end, as it is let go.
 */
internal fun backGestureTransition(): ContentTransform {
    val total = BugeyeMotion.BASE
    val leave = fadeOut(tween(total / 10, total * 9 / 10, LinearEasing))
    return (EnterTransition.None togetherWith leave).apply { targetContentZIndex = -1f }
}

private val BackProgress = CubicBezierEasing(0f, 0f, 0f, 1f)

/**
 * Wraps one route while the back gesture drives it. The leaving screen shrinks to 90 % with rounding corners and a
 * shadow; the screen beneath starts dimmed and a little larger, and settles as the swipe goes on. With [active] false
 * it does nothing, so normal navigation is untouched.
 */
@Composable
internal fun AnimatedContentScope.BackGestureFrame(
    active: () -> Boolean,
    incoming: () -> Boolean,
    reduced: Boolean,
    content: @Composable () -> Unit,
) {
    val away by transition.animateFloat(
        transitionSpec = { tween(BugeyeMotion.BASE, easing = BackProgress) },
        label = "backAway",
    ) { if (it == EnterExitState.Visible) 0f else 1f }
    val canvas = BugeyeTheme.colors.canvas
    Box(
        Modifier
            .graphicsLayer {
                if (active() && !reduced && !incoming()) {
                    val shape = RoundedCornerShape((24 * away).dp)
                    scaleX = 1f - 0.1f * away
                    scaleY = scaleX
                    translationX = 10.dp.toPx() * away
                    shadowElevation = 12.dp.toPx() * away
                    this.shape = shape
                    clip = true
                }
            }
            .drawBehind { if (active() && !reduced && !incoming()) drawRect(canvas) }
            .drawWithContent {
                if (active() && !reduced && incoming()) {
                    val grow = 1f + 0.04f * away
                    scale(grow, grow) { this@drawWithContent.drawContent() }
                    drawRect(Color.Black.copy(alpha = 0.3f * away))
                } else {
                    drawContent()
                }
            },
    ) { content() }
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
