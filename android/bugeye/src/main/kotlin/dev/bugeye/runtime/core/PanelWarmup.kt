package dev.bugeye.runtime.core

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import dev.bugeye.runtime.launcher.EntryIo
import dev.bugeye.runtime.theme.BugeyeCodeFont
import dev.bugeye.runtime.theme.BugeyeFont
import kotlin.math.roundToInt

/**
 * Loads what the panel's first frame would otherwise read on the main thread: the font file, the app's name,
 * version and icon from the package manager, and the tile counts from disk.
 */
internal object PanelWarmup {

    /** Waits until the main thread is idle, so the host's own start never shares the CPU with it. */
    fun schedule(context: Context) {
        Handler(Looper.getMainLooper()).post {
            Looper.myQueue().addIdleHandler {
                EntryIo.run { warm(context.applicationContext) }
                false
            }
        }
    }

    private fun warm(context: Context) {
        val density = context.resources.displayMetrics.density
        AppIdentity.cached(context).icon((AppIconSize.value * density).roundToInt())
        ToolUsage(context).counts()
        val fonts = createFontFamilyResolver(context)
        listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).forEach {
            fonts.resolve(BugeyeFont, it)
        }
        fonts.resolve(BugeyeCodeFont)
    }
}
