package dev.bugeye.runtime.theme

import android.content.SharedPreferences
import androidx.core.content.edit
import dev.bugeye.BugeyeAppearance

/** Light or dark: the choice saved from the toggle, then the config, then the host app. */
internal object Appearance {
    fun night(chosen: BugeyeAppearance, configured: BugeyeAppearance, hostNight: Boolean): Boolean =
        when (chosen.takeUnless { it == BugeyeAppearance.Auto } ?: configured) {
            BugeyeAppearance.Light -> false
            BugeyeAppearance.Dark -> true
            BugeyeAppearance.Auto -> hostNight
        }
}

/** The toggle's choice, in Bugeye's own preferences. Auto is stored as nothing, so the config decides. */
internal class AppearanceStore(private val prefs: SharedPreferences) {
    var chosen: BugeyeAppearance
        get() = when (prefs.getString(KEY, null)) {
            "light" -> BugeyeAppearance.Light
            "dark" -> BugeyeAppearance.Dark
            else -> BugeyeAppearance.Auto
        }
        set(value) = prefs.edit {
            if (value == BugeyeAppearance.Auto) remove(KEY) else putString(KEY, value.name.lowercase())
        }

    private companion object {
        const val KEY = "appearance"
    }
}
