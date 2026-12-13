package dev.bugeye

import androidx.annotation.ColorInt

/** Optional settings, applied through [Bugeye.configure]. */
public class BugeyeConfig private constructor(
    /** Accent as an ARGB int. Null follows the host app's `colorPrimary`, then cyan; Compose-only apps should set it. */
    @get:ColorInt public val accent: Int?,
    /** Short text added to the entry notification title, such as a build variant. */
    public val badgeText: String?,
    /** Records uncaught exceptions as crashes, then passes them to the previous handler. */
    public val captureUncaughtExceptions: Boolean,
    /** Ongoing notification that opens the tools. Needs POST_NOTIFICATIONS on Android 13+. */
    public val showNotification: Boolean,
    /** Dynamic launcher shortcut. Skipped when the app already uses every dynamic shortcut slot. */
    public val addAppShortcut: Boolean,
    /** Shaking the device opens the tools while the app is in the foreground. */
    public val openOnShake: Boolean,
    /** Floating bubble that opens the tools. Hold to peek at failures; drag onto the cross to hide until restart. */
    public val showBubble: Boolean,
    /** Hosts the connectivity probe offers. Empty means the screen asks for a host. */
    public val probeHosts: List<String>,
    /** Light or dark; light by default. [BugeyeAppearance.Auto] follows the app's resolved night mode. */
    public val appearance: BugeyeAppearance,
    /** Starts with the AI bridge on, until someone picks otherwise in Bugeye Settings. Off by default. */
    public val aiBridge: Boolean,
) {

    /** Collects the settings for a [BugeyeConfig]. Every setting is optional. */
    public class Builder {
        private var accent: Int? = null
        private var badgeText: String? = null
        private var captureUncaughtExceptions: Boolean = true
        private var showNotification: Boolean = true
        private var addAppShortcut: Boolean = true
        private var openOnShake: Boolean = true
        private var showBubble: Boolean = true
        private var probeHosts: List<String> = emptyList()
        private var appearance: BugeyeAppearance = BugeyeAppearance.Light
        private var aiBridge: Boolean = false

        /** Sets [BugeyeConfig.accent]; pass null to follow the host app, then cyan. */
        public fun accent(@ColorInt accent: Int?): Builder = apply { this.accent = accent }

        /** Sets [BugeyeConfig.badgeText]; pass null for none. */
        public fun badgeText(badgeText: String?): Builder = apply { this.badgeText = badgeText }

        /** Sets [BugeyeConfig.captureUncaughtExceptions]. */
        public fun captureUncaughtExceptions(enabled: Boolean): Builder = apply { captureUncaughtExceptions = enabled }

        /** Sets [BugeyeConfig.showNotification]. */
        public fun showNotification(enabled: Boolean): Builder = apply { showNotification = enabled }

        /** Sets [BugeyeConfig.addAppShortcut]. */
        public fun addAppShortcut(enabled: Boolean): Builder = apply { addAppShortcut = enabled }

        /** Sets [BugeyeConfig.openOnShake]. */
        public fun openOnShake(enabled: Boolean): Builder = apply { openOnShake = enabled }

        /** Sets [BugeyeConfig.showBubble]. */
        public fun showBubble(enabled: Boolean): Builder = apply { showBubble = enabled }

        /** Sets [BugeyeConfig.probeHosts]. */
        public fun probeHosts(hosts: List<String>): Builder = apply { probeHosts = hosts.toList() }

        /** Sets [BugeyeConfig.appearance]. */
        public fun appearance(appearance: BugeyeAppearance): Builder = apply { this.appearance = appearance }

        /** Sets [BugeyeConfig.aiBridge]. */
        public fun aiBridge(enabled: Boolean): Builder = apply { aiBridge = enabled }

        /** The settings collected so far, as an immutable [BugeyeConfig]. */
        public fun build(): BugeyeConfig = BugeyeConfig(
            accent = accent,
            badgeText = badgeText,
            captureUncaughtExceptions = captureUncaughtExceptions,
            showNotification = showNotification,
            addAppShortcut = addAppShortcut,
            openOnShake = openOnShake,
            showBubble = showBubble,
            probeHosts = probeHosts,
            appearance = appearance,
            aiBridge = aiBridge,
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
            showBubble == other.showBubble &&
            probeHosts == other.probeHosts &&
            appearance == other.appearance &&
            aiBridge == other.aiBridge
    }

    override fun hashCode(): Int {
        var result = accent ?: 0
        result = 31 * result + (badgeText?.hashCode() ?: 0)
        result = 31 * result + captureUncaughtExceptions.hashCode()
        result = 31 * result + showNotification.hashCode()
        result = 31 * result + addAppShortcut.hashCode()
        result = 31 * result + openOnShake.hashCode()
        result = 31 * result + showBubble.hashCode()
        result = 31 * result + probeHosts.hashCode()
        result = 31 * result + appearance.hashCode()
        result = 31 * result + aiBridge.hashCode()
        return result
    }

    override fun toString(): String = "BugeyeConfig(accent=$accent, badgeText=$badgeText, " +
        "captureUncaughtExceptions=$captureUncaughtExceptions, showNotification=$showNotification, " +
        "addAppShortcut=$addAppShortcut, openOnShake=$openOnShake, showBubble=$showBubble, " +
        "probeHosts=$probeHosts, appearance=$appearance, aiBridge=$aiBridge)"
}
