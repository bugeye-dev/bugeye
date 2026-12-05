package dev.bugeye.sample

import android.app.Application
import androidx.compose.ui.graphics.Color
import dev.bugeye.core.Bugeye
import dev.bugeye.core.BugeyeConfig
import dev.bugeye.flags.Flag
import dev.bugeye.links.DevLink
import dev.bugeye.startup.LaunchTimer
import dev.bugeye.storage.SharedPrefsSource

class SampleApp : Application() {

    override fun onCreate() {
        LaunchTimer.install(this, MainActivity::class.java)
        super.onCreate()

        // Bugeye installs itself at process start; this call only applies settings.
        Bugeye.install(
            this,
            BugeyeConfig(accent = Color(0xFF2DD4BF), buildLabel = "Sample"),
        )

        Bugeye.registerFlags(
            Flag(key = "new_layout", title = "New layout", description = "Switches the sample to its experimental layout."),
            Flag(key = "verbose_logging", title = "Verbose logging", description = "Logs extra detail while testing."),
        )
        Bugeye.setLinks(
            listOf(
                DevLink(label = "Sample home", uri = "bugeyesample://demo/home"),
                DevLink(label = "Sample details", uri = "bugeyesample://demo/details"),
            )
        )
        Bugeye.setPrefsSource(
            SharedPrefsSource(getSharedPreferences("sample_prefs", MODE_PRIVATE))
        )
        Bugeye.setGlobalProperties(mapOf("app_version" to "0.1.0", "environment" to "sample"))
        getSharedPreferences("sample_prefs", MODE_PRIVATE).edit()
            .putString("greeting", "hello")
            .putInt("launch_count", 1)
            .apply()
    }
}
