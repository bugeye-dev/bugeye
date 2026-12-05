package dev.bugeye

import androidx.annotation.ColorInt

/**
 * Optional settings, applied through [Bugeye.configure].
 *
 * @property accent Accent colour used across every screen, as an ARGB int. Defaults to teal.
 * @property buildLabel Short text appended to the entry notification title, e.g. a build variant.
 * @property captureUncaughtExceptions When true, uncaught exceptions are recorded as crashes
 * before being passed on to whichever handler was installed first.
 * @property showNotification When true, a low-priority ongoing notification opens the tools. On
 * Android 13 and later it needs the `POST_NOTIFICATIONS` permission; without it the notification
 * is skipped and the Bugeye home screen offers a row to grant it.
 * @property addAppShortcut When true, a dynamic launcher shortcut named "Bugeye" opens the tools.
 * It is never added if the app already uses every dynamic shortcut slot.
 * @property openOnShake When true, shaking the device opens the tools while the app is in the
 * foreground.
 * @property showBubble When true, a small draggable bubble floats over the app's activities and
 * opens the tools when tapped. Long-pressing it hides it until the process restarts.
 */
public data class BugeyeConfig(
    @param:ColorInt @get:ColorInt val accent: Int? = null,
    val buildLabel: String? = null,
    val captureUncaughtExceptions: Boolean = true,
    val showNotification: Boolean = true,
    val addAppShortcut: Boolean = true,
    val openOnShake: Boolean = true,
    val showBubble: Boolean = true,
)
