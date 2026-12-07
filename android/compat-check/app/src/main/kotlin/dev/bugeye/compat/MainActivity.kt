package dev.bugeye.compat

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.widget.TextView
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import dev.bugeye.Bugeye
import dev.bugeye.datastore.BugeyeDataStore
import dev.bugeye.flags.Flag
import dev.bugeye.links.DevLink
import dev.bugeye.okhttp.BugeyeInterceptor
import okhttp3.OkHttpClient

private val Context.settings: DataStore<Preferences> by preferencesDataStore(name = "settings")

class MainActivity : Activity() {

    private val newLayout = Flag(key = "new_layout", title = "New layout", defaultEnabled = true)

    val client: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(BugeyeInterceptor())
        .build()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Bugeye.configure {
            accent(Color.parseColor("#2DD4BF"))
            badgeText("Compat")
        }
        Bugeye.registerFlags(newLayout)
        Bugeye.setLinks(listOf(DevLink(title = "Home", url = "compat://home")))
        Bugeye.logEvent("compat_opened", mapOf("flag" to Bugeye.isEnabled(newLayout.key)))
        Bugeye.addFlagsListener { enabled -> Bugeye.leaveBreadcrumb("flags: $enabled") }
        BugeyeDataStore.register(name = "settings", dataStore = applicationContext.settings)

        setContentView(TextView(this).apply { text = "Bugeye compat check" })
    }
}
