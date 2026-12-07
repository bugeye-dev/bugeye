package dev.bugeye.runtime.launcher

import android.app.ActivityManager
import android.graphics.Color
import android.os.Build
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
import dev.bugeye.runtime.theme.BugeyeMotion
import dev.bugeye.runtime.theme.BugeyeTheme

internal class BugeyeHostActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        current = this
        // Edge-to-edge is mandatory at recent target SDKs. Bar icons follow the theme: dark icons on light.
        val night = BugeyeTheme.colors.night
        enableEdgeToEdge(
            statusBarStyle = if (night) {
                SystemBarStyle.dark(
                    Color.TRANSPARENT,
                )
            } else {
                SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
            },
            navigationBarStyle = if (night) {
                SystemBarStyle.dark(
                    Color.TRANSPARENT,
                )
            } else {
                SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
            },
        )
        super.onCreate(savedInstanceState)
        // The notification and shortcut start the tools directly, with no picture of the app yet.
        if (savedInstanceState == null && !intent.getBooleanExtra(EXTRA_CAPTURED, false)) {
            ExportLifecycle.onToolsStarted(application)
        }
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

    /** Shrinks into the bubble when it was the bubble that opened the panel. */
    @Suppress("DEPRECATION")
    override fun finish() {
        val exit = if (BugeyeMotion.reduced(this)) 0 else BubbleOrigin.closeAnimation()
        super.finish()
        if (exit != 0) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, exit)
            } else {
                overridePendingTransition(0, exit)
            }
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

        /** Set when the app was pictured before the tools started. */
        const val EXTRA_CAPTURED = "dev.bugeye.extra.CAPTURED"
    }
}
