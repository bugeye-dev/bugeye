package dev.bugeye.runtime.theme

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.bugeye.BugeyeAppearance

/** Reads are snapshot-aware, so changing the accent or night mode recomposes any screen showing. */
internal object BugeyeTheme {

    private var resolved: AccentResolver.Result = AccentResolver.resolve(config = null, host = null)
    private var night = false
    private var hostNight = false
    private var configured = BugeyeAppearance.Light

    var colors: BugeyeColors by mutableStateOf(BugeyeColors.of(resolved, night))
        private set

    /** The toggle's saved choice; Auto means none, so the config decides. */
    var chosen: BugeyeAppearance by mutableStateOf(BugeyeAppearance.Auto)
        private set

    /** Applies the accent convention: [config] first, then [host], then cyan. */
    fun resolveAccent(config: Int?, host: Int?) {
        resolved = AccentResolver.resolve(config, host)
        rebuild()
    }

    /** Light is the default; dark follows the host's resolved night mode. */
    fun setNight(value: Boolean) {
        night = value
        rebuild()
    }

    /** [host]'s configuration already carries any in-app night override (AppCompat sets it per activity). */
    fun resolveNight(host: Context, configured: BugeyeAppearance) {
        hostNight = host.resources.configuration.isNight()
        this.configured = configured
        choose(chosen)
    }

    fun choose(value: BugeyeAppearance) {
        chosen = value
        setNight(Appearance.night(value, configured, hostNight))
    }

    private fun rebuild() {
        colors = BugeyeColors.of(resolved, night)
    }

    private fun Configuration.isNight() = uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
}
