package dev.bugeye.runtime.launcher

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.bugeye.runtime.core.HubScreen
import dev.bugeye.runtime.export.ExportLifecycle

internal class BugeyeHostActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        current = this
        // Edge-to-edge is mandatory at recent target SDKs. Bar icons stay light, as this UI is always dark.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        setContent {
            HubScreen()
        }
    }

    override fun onDestroy() {
        if (current === this) current = null
        // Closed for good, not turned: the screenshot of the app is no longer needed.
        if (isFinishing) ExportLifecycle.onToolsClosed()
        super.onDestroy()
    }

    companion object {
        /** The open tools, for [dev.bugeye.Bugeye.close]. Main thread only. */
        var current: BugeyeHostActivity? = null
            private set
    }
}
