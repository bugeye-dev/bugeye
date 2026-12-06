package dev.bugeye.sample

import android.app.Application
import android.util.Log
import dev.bugeye.Bugeye
import dev.bugeye.flags.Flag
import dev.bugeye.links.DevLink
import dev.bugeye.startup.LaunchTimer

class SampleApp : Application() {

    override fun onCreate() {
        LaunchTimer.install(this, MainActivity::class.java)
        super.onCreate()

        // The Bugeye runtime starts itself in debug builds; this call only applies settings.
        Bugeye.configure {
            accent(0xFF2DD4BF.toInt())
            badgeText("Sample")
            probeHosts(listOf("httpbin.org"))
        }

        Bugeye.registerFlags(
            Flag(key = "new_layout", title = "New layout", summary = "Switches the sample to its experimental layout."),
            Flag(key = "verbose_logging", title = "Verbose logging", summary = "Logs extra detail while testing."),
        )
        Bugeye.addFlagsListener { enabled -> Log.d("Sample", "flags on: $enabled") }
        Bugeye.setLinks(
            listOf(
                DevLink(title = "Sample home", url = "bugeyesample://demo/home"),
                DevLink(title = "Sample details", url = "bugeyesample://demo/details"),
            ),
        )
        Bugeye.setGlobalProperties(mapOf("app_version" to "0.1.0", "environment" to "sample"))
        getSharedPreferences("sample_prefs", MODE_PRIVATE).edit()
            .putString("greeting", "hello")
            .putInt("launch_count", 1)
            .apply()
    }
}
