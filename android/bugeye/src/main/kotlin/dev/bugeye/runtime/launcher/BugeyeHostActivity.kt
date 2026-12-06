package dev.bugeye.runtime.launcher

import android.app.ActivityManager
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.drawable.toBitmap
import dev.bugeye.runtime.R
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
        labelTaskCard()
        setContent {
            HubScreen()
        }
    }

    /** Recents otherwise shows the host app's icon and no name for this task. */
    @Suppress("DEPRECATION")
    private fun labelTaskCard() {
        val icon = ResourcesCompat.getDrawable(resources, R.drawable.ic_bugeye_task, theme) ?: return
        setTaskDescription(ActivityManager.TaskDescription("Bugeye", icon.toBitmap(96, 96)))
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
