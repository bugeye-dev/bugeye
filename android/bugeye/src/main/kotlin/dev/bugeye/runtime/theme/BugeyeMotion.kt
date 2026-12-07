package dev.bugeye.runtime.theme

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/** Durations, easings and springs from the design system. */
internal object BugeyeMotion {
    const val FAST = 180
    const val BASE = 280
    const val SLOW = 620
    const val SEARCH_MORPH = 250
    const val BUTTON_PRESS = 200
    const val MIN_PRESS_HOLD = 90L
    const val FADE_OUT = 100
    const val COPIED_HOLD_MS = 1200L

    /** The panel closing into the bubble; the same figure is in the `bugeye_close_into_*` animations. */
    const val CLOSE_MS = 200L

    /** The bubble coming back after the panel has closed. */
    const val BUBBLE_RETURN_MS = 150L

    /** The bubble's ring turning to the error colour. */
    const val BUBBLE_RING_MS = 200L

    /** The count badge popping in: the only other place a little bounce is allowed. */
    const val BADGE_DAMPING = 0.6f
    const val BADGE_STIFFNESS = 800f

    /** The badge going away once the panel is open. */
    const val BADGE_CLEAR_MS = 150L

    /** The same springs as [spatial] and [spatialFast], for view animations that cannot take a spec. */
    const val SPATIAL_DAMPING = 0.9f
    const val SPATIAL_STIFFNESS = 700f
    const val SPATIAL_FAST_STIFFNESS = 1400f

    /** The bubble lifts when picked up. */
    const val BUBBLE_LIFT_MS = 120L
    const val BUBBLE_LIFT_SCALE = 1.06f

    /** The bubble's landing is one of the two places allowed to overshoot a little. */
    const val BUBBLE_SNAP_DAMPING = 0.75f
    const val BUBBLE_SNAP_STIFFNESS = 400f

    /** A live list takes new rows at most this often, about four times a second. */
    const val LIVE_BATCH_MS = 250L

    /** Light and dark cross-fading into each other. */
    const val THEME_FADE = 220

    /** One sweep of the in-flight shimmer. */
    const val SHIMMER_MS = 1200

    val ease = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
    val easeInOut = CubicBezierEasing(0.65f, 0f, 0.35f, 1f)

    fun <T> snappy() = spring<T>(dampingRatio = 0.8f, stiffness = 700f)

    fun <T> gentle() = spring<T>(dampingRatio = 0.9f, stiffness = 380f)

    fun <T> pop() = spring<T>(dampingRatio = 0.55f, stiffness = 500f)

    /** Rows, panels and indicators moving: nearly critically damped, so data never bounces. */
    fun <T> spatial() = spring<T>(dampingRatio = 0.9f, stiffness = 700f)

    /** Chevrons and small pops. */
    fun <T> spatialFast() = spring<T>(dampingRatio = 0.9f, stiffness = 1400f)

    /** Colour and alpha. */
    fun <T> effects() = spring<T>(dampingRatio = 1f, stiffness = 1600f)

    /** Content arriving. */
    fun <T> fadeIn() = tween<T>(FAST, easing = ease)

    /** Content leaving: shorter than it arrived. */
    fun <T> fadeOut() = tween<T>(FADE_OUT, easing = easeInOut)

    /** True when the user turned animations off in system settings: no movement or scale, fades stay. */
    fun reduced(context: Context): Boolean =
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
}

/** Read once per call site: a settings read per row on every recomposition adds up in a long list. */
@Composable
internal fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) { BugeyeMotion.reduced(context) }
}
