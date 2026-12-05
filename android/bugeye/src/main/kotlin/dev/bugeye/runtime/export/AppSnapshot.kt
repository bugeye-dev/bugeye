package dev.bugeye.runtime.export

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.graphics.createBitmap
import dev.bugeye.runtime.launcher.BubbleView
import dev.bugeye.runtime.launcher.BugeyeHostActivity
import java.io.ByteArrayOutputStream

/**
 * The host app as it looked just before the tools opened, kept in memory only: never written to disk
 * until an export asks for it, dropped after an export and when the tools close.
 *
 * Never Bugeye's own UI: the tools' activity is skipped, and the floating bubble is hidden while the
 * window is drawn (which is why a window with a bubble is drawn with `View.draw` instead of
 * `PixelCopy`, which copies the bubble along with everything else). Content that only a surface can
 * show (video, maps) is blank in a drawn capture.
 *
 * A window marked `FLAG_SECURE` (a card or one-time-code screen) is never captured; [availability]
 * says so, and the share screen shows that the screen blocks screenshots.
 */
internal object AppSnapshot {

    @Volatile
    private var bitmap: Bitmap? = null

    /** Bumped by every capture and discard, so a late `PixelCopy` result cannot resurrect a dropped image. */
    private var generation = 0

    /** What the share screen can offer. Observable, so a screen that reads it follows every capture and discard. */
    var availability by mutableStateOf(ScreenshotAvailability.NONE)
        private set

    /** True while a screenshot is held. */
    val isAvailable: Boolean get() = bitmap != null

    /** Whether a window with these `LayoutParams.flags` must not be captured. */
    fun isSecure(windowFlags: Int): Boolean = windowFlags and WindowManager.LayoutParams.FLAG_SECURE != 0

    /** Records that the screen under the tools blocks screenshots; nothing is held. */
    fun markBlocked() {
        discard()
        availability = ScreenshotAvailability.BLOCKED_BY_SECURE_WINDOW
    }

    private fun hold(image: Bitmap) {
        bitmap = image
        availability = ScreenshotAvailability.AVAILABLE
    }

    /** Captures [host]'s window. Main thread only; any other call does nothing. */
    fun capture(host: Activity?) {
        if (Looper.myLooper() != Looper.getMainLooper()) return
        // Whatever was held belongs to an earlier open: never keep it past this one.
        discard()
        if (host == null || host is BugeyeHostActivity || host.isFinishing) return
        if (isSecure(host.window?.attributes?.flags ?: 0)) {
            markBlocked()
            return
        }
        val decor = host.window?.decorView as? ViewGroup ?: return
        if (decor.width <= 0 || decor.height <= 0) return
        val target = try {
            createBitmap(decor.width, decor.height)
        } catch (_: OutOfMemoryError) {
            return
        }
        val mine = ++generation
        val bubbles = (0 until decor.childCount).map { decor.getChildAt(it) }.filterIsInstance<BubbleView>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bubbles.isEmpty()) {
            try {
                PixelCopy.request(host.window, target, { result ->
                    if (result == PixelCopy.SUCCESS && generation == mine) hold(target)
                }, Handler(Looper.getMainLooper()))
                return
            } catch (_: IllegalArgumentException) {
                // The window has no surface to copy from: draw it instead.
            }
        }
        val visibility = bubbles.map { it.visibility }
        bubbles.forEach { it.visibility = android.view.View.INVISIBLE }
        try {
            decor.draw(Canvas(target))
            hold(target)
        } finally {
            bubbles.forEachIndexed { index, bubble -> bubble.visibility = visibility[index] }
        }
    }

    /** The screenshot as PNG bytes, or null when there is none. Safe from any thread. */
    fun png(): ByteArray? {
        val held = bitmap ?: return null
        val out = ByteArrayOutputStream()
        return if (held.compress(Bitmap.CompressFormat.PNG, 100, out)) out.toByteArray() else null
    }

    /** Drops the screenshot. */
    fun discard() {
        generation++
        bitmap = null
        availability = ScreenshotAvailability.NONE
    }
}

/** Whether the share screen has a screenshot to attach, and if not, why. */
internal enum class ScreenshotAvailability { AVAILABLE, BLOCKED_BY_SECURE_WINDOW, NONE }
