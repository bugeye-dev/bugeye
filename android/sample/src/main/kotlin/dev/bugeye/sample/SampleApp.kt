package dev.bugeye.sample

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.bugeye.Bugeye
import dev.bugeye.datastore.BugeyeDataStore
import dev.bugeye.flags.Flag
import dev.bugeye.links.DevLink
import dev.bugeye.startup.LaunchTimer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

val Context.settings: DataStore<Preferences> by preferencesDataStore(name = "settings")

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
        registerSampleTools(this)
        Bugeye.setGlobalProperties(mapOf("app_version" to "0.1.0", "environment" to "sample"))
        getSharedPreferences("sample_prefs", MODE_PRIVATE).edit()
            .putString("greeting", "hello")
            .putInt("launch_count", 1)
            .apply()

        BugeyeDataStore.register(name = "settings", dataStore = settings)
        CoroutineScope(Dispatchers.IO).launch {
            settings.edit { prefs ->
                if (prefs.asMap().isNotEmpty()) return@edit
                prefs[booleanPreferencesKey("dark_mode")] = false
                prefs[floatPreferencesKey("font_scale")] = 1f
                prefs[intPreferencesKey("sync_interval_minutes")] = 30
                prefs[longPreferencesKey("last_sync")] = System.currentTimeMillis()
                prefs[stringSetPreferencesKey("topics")] = setOf("news", "deals")
            }
        }
    }
}
