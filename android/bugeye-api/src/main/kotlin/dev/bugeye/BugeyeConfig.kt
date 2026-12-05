package dev.bugeye

import androidx.annotation.ColorInt

/**
 * Optional settings, applied through [Bugeye.configure].
 *
 * Build one with [Builder], or let the Kotlin DSL do it for you:
 *
 * ```kotlin
 * Bugeye.configure {
 *     accent(0xFF2DD4BF.toInt())
 *     badgeText("QA")
 * }
 * ```
 *
 * From Java: `Bugeye.configure(new BugeyeConfig.Builder().accent(color).badgeText("QA").build())`.
 *
 * @property accent Accent colour used across every screen, as an ARGB int. Defaults to teal.
 * @property badgeText Short text appended to the entry notification title, e.g. a build variant.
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
public class BugeyeConfig private constructor(
    @get:ColorInt public val accent: Int?,
    public val badgeText: String?,
    public val captureUncaughtExceptions: Boolean,
    public val showNotification: Boolean,
    public val addAppShortcut: Boolean,
    public val openOnShake: Boolean,
    public val showBubble: Boolean,
) {

    /** Collects the settings for a [BugeyeConfig]. Every setting is optional and returns this builder. */
    public class Builder {
        private var accent: Int? = null
        private var badgeText: String? = null
        private var captureUncaughtExceptions: Boolean = true
        private var showNotification: Boolean = true
        private var addAppShortcut: Boolean = true
        private var openOnShake: Boolean = true
        private var showBubble: Boolean = true

        /** Sets [BugeyeConfig.accent]; pass null for the default teal. */
        public fun accent(@ColorInt accent: Int?): Builder = apply { this.accent = accent }

        /** Sets [BugeyeConfig.badgeText]; pass null for none. */
        public fun badgeText(badgeText: String?): Builder = apply { this.badgeText = badgeText }

        /** Sets [BugeyeConfig.captureUncaughtExceptions]. */
        public fun captureUncaughtExceptions(enabled: Boolean): Builder =
            apply { captureUncaughtExceptions = enabled }

        /** Sets [BugeyeConfig.showNotification]. */
        public fun showNotification(enabled: Boolean): Builder = apply { showNotification = enabled }

        /** Sets [BugeyeConfig.addAppShortcut]. */
        public fun addAppShortcut(enabled: Boolean): Builder = apply { addAppShortcut = enabled }

        /** Sets [BugeyeConfig.openOnShake]. */
        public fun openOnShake(enabled: Boolean): Builder = apply { openOnShake = enabled }

        /** Sets [BugeyeConfig.showBubble]. */
        public fun showBubble(enabled: Boolean): Builder = apply { showBubble = enabled }

        /** The settings collected so far, as an immutable [BugeyeConfig]. */
        public fun build(): BugeyeConfig = BugeyeConfig(
            accent = accent,
            badgeText = badgeText,
            captureUncaughtExceptions = captureUncaughtExceptions,
            showNotification = showNotification,
            addAppShortcut = addAppShortcut,
            openOnShake = openOnShake,
            showBubble = showBubble,
        )
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BugeyeConfig) return false
        return accent == other.accent &&
            badgeText == other.badgeText &&
            captureUncaughtExceptions == other.captureUncaughtExceptions &&
            showNotification == other.showNotification &&
            addAppShortcut == other.addAppShortcut &&
            openOnShake == other.openOnShake &&
            showBubble == other.showBubble
    }

    override fun hashCode(): Int {
        var result = accent ?: 0
        result = 31 * result + (badgeText?.hashCode() ?: 0)
        result = 31 * result + captureUncaughtExceptions.hashCode()
        result = 31 * result + showNotification.hashCode()
        result = 31 * result + addAppShortcut.hashCode()
        result = 31 * result + openOnShake.hashCode()
        result = 31 * result + showBubble.hashCode()
        return result
    }

    override fun toString(): String =
        "BugeyeConfig(accent=$accent, badgeText=$badgeText, " +
            "captureUncaughtExceptions=$captureUncaughtExceptions, showNotification=$showNotification, " +
            "addAppShortcut=$addAppShortcut, openOnShake=$openOnShake, showBubble=$showBubble)"
}
