package dev.bugeye.compat

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.widget.TextView
import dev.bugeye.Bugeye
import dev.bugeye.BugeyeConfig
import dev.bugeye.flags.Flag
import dev.bugeye.links.DevLink
import dev.bugeye.okhttp.BugeyeInterceptor
import okhttp3.OkHttpClient

/** A View-only screen that touches the public surface of every Bugeye library. */
class MainActivity : Activity() {

    private val newLayout = Flag(key = "new_layout", title = "New layout", defaultEnabled = true)

    val client: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(BugeyeInterceptor())
        .build()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Bugeye.configure(BugeyeConfig(accent = Color.parseColor("#2DD4BF"), buildLabel = "Compat"))
        Bugeye.registerFlags(newLayout)
        Bugeye.setLinks(listOf(DevLink(label = "Home", uri = "compat://home")))
        Bugeye.logEvent("compat_opened", mapOf("flag" to Bugeye.isEnabled(newLayout)))
        Bugeye.addFlagsListener { enabled -> Bugeye.leaveBreadcrumb("flags: $enabled") }

        setContentView(TextView(this).apply { text = "Bugeye compat check" })
    }
}
