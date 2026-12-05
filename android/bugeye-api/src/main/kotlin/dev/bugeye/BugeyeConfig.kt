package dev.bugeye

import androidx.annotation.ColorInt

/**
 * Optional settings, applied through [Bugeye.configure].
 *
 * @property accent Accent colour used across every screen, as an ARGB int. Defaults to teal.
 * @property buildLabel Short text appended to the entry notification title, e.g. a build variant.
 * @property captureUncaughtExceptions When true, uncaught exceptions are recorded as crashes
 * before being passed on to whichever handler was installed first.
 * @property showNotification When true, a low-priority ongoing notification opens the tools.
 */
public data class BugeyeConfig(
    @param:ColorInt @get:ColorInt val accent: Int? = null,
    val buildLabel: String? = null,
    val captureUncaughtExceptions: Boolean = true,
    val showNotification: Boolean = true,
)
