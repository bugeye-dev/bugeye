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
 * Held in memory only, until an export asks for it. Dropped after an export and when the tools close.
 * A window with a bubble is drawn with `View.draw`, as `PixelCopy` would copy the bubble too.
 * A `FLAG_SECURE` window is never captured, see [availability].
 */
internal object AppSnapshot {

    @Volatile
    private var bitmap: Bitmap? = null

    /** Bumped on every capture and discard, so a late `PixelCopy` result can't revive a dropped image. */
    private var generation = 0

    var availability by mutableStateOf(ScreenshotAvailability.NONE)
        private set

    val isAvailable: Boolean get() = bitmap != null

    fun isSecure(windowFlags: Int): Boolean = windowFlags and WindowManager.LayoutParams.FLAG_SECURE != 0

    fun markBlocked() {
        discard()
        availability = ScreenshotAvailability.BLOCKED_BY_SECURE_WINDOW
    }

    private fun hold(image: Bitmap) {
        bitmap = image
        availability = ScreenshotAvailability.AVAILABLE
    }

    fun capture(host: Activity?) {
        if (Looper.myLooper() != Looper.getMainLooper()) return
        // Whatever was held belongs to an earlier open.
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

    fun png(): ByteArray? {
        val held = bitmap ?: return null
        val out = ByteArrayOutputStream()
        return if (held.compress(Bitmap.CompressFormat.PNG, 100, out)) out.toByteArray() else null
    }

    fun discard() {
        generation++
        bitmap = null
        availability = ScreenshotAvailability.NONE
    }
}

internal enum class ScreenshotAvailability { AVAILABLE, BLOCKED_BY_SECURE_WINDOW, NONE }
