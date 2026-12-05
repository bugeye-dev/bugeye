package dev.bugeye.core

import androidx.compose.ui.graphics.Color

/**
 * Optional settings, applied through [Bugeye.install] (or [Bugeye.configure]).
 *
 * @property accent Accent colour used across every screen. Defaults to teal.
 * @property buildLabel Short text appended to the entry notification title, e.g. a build variant.
 * @property captureUncaughtExceptions When true, uncaught exceptions are recorded as crashes
 * before being passed on to whichever handler was installed first.
 * @property showNotification When true, a low-priority ongoing notification opens the tools.
 */
data class BugeyeConfig(
    val accent: Color? = null,
    val buildLabel: String? = null,
    val captureUncaughtExceptions: Boolean = true,
    val showNotification: Boolean = true,
)
