package dev.bugeye.runtime.theme

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith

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

/** A short vertical roll for a value that changes in place; only a fade when motion is reduced. */
internal fun statusRoll(reduced: Boolean): ContentTransform {
    if (reduced) return fadeIn(BugeyeMotion.fadeIn()) togetherWith fadeOut(BugeyeMotion.fadeOut())
    return (slideInVertically(BugeyeMotion.spatial()) { it / 3 } + fadeIn(BugeyeMotion.fadeIn())) togetherWith
        (slideOutVertically(BugeyeMotion.spatial()) { -it / 3 } + fadeOut(BugeyeMotion.fadeOut()))
}
