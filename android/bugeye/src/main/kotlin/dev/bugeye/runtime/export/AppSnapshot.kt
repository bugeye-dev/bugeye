package dev.bugeye.runtime.export

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Picture
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.graphics.createBitmap
import dev.bugeye.runtime.launcher.BubbleView
import dev.bugeye.runtime.launcher.BugeyeHostActivity
import java.io.ByteArrayOutputStream

/**
 * Held in memory only, until an export asks for it. Dropped after an export and when the tools close.
 * A window with a bubble is drawn with `View.draw` and the bubble hidden, as `PixelCopy` would copy the bubble too.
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

    /**
     * Never throws: if the capture fails, the tools open without a screenshot.
     * [live] is false for a screen that has left the front, which is drawn rather than copied.
     */
    fun capture(host: Activity?, live: Boolean = true) {
        if (Looper.myLooper() != Looper.getMainLooper()) return
        // Whatever was held belongs to an earlier open.
        discard()
        try {
            take(host, live)
        } catch (e: Exception) {
            skip(e)
        } catch (e: OutOfMemoryError) {
            skip(e)
        }
    }

    private fun skip(reason: Throwable) {
        discard()
        Log.w(TAG, "screenshot skipped: $reason")
    }

    private fun take(host: Activity?, live: Boolean) {
        if (host == null || host is BugeyeHostActivity || host.isFinishing || host.isDestroyed) return
        val window = host.window ?: return
        if (isSecure(window.attributes.flags)) {
            markBlocked()
            return
        }
        val decor = window.decorView as? ViewGroup ?: return
        if (decor.width <= 0 || decor.height <= 0) return
        val bubbles = (0 until decor.childCount).map { decor.getChildAt(it) }.filterIsInstance<BubbleView>()
        if (live && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bubbles.isEmpty()) {
            val target = createBitmap(decor.width, decor.height)
            val mine = ++generation
            try {
                PixelCopy.request(window, target, { result ->
                    if (result == PixelCopy.SUCCESS && generation == mine) hold(target)
                }, Handler(Looper.getMainLooper()))
                return
            } catch (_: IllegalArgumentException) {
                // The window has no surface to copy from: draw it instead.
            }
        }
        hold(drawWithout(decor, bubbles))
    }

    private fun drawWithout(decor: ViewGroup, bubbles: List<View>): Bitmap {
        val visibility = bubbles.map { it.visibility }
        bubbles.forEach { it.visibility = View.INVISIBLE }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) return record(decor)
            // Fine before API 26, which has no hardware bitmaps; on 26 and 27 one throws and skips the screenshot.
            return createBitmap(decor.width, decor.height).also { decor.draw(Canvas(it)) }
        } finally {
            bubbles.forEachIndexed { index, bubble -> bubble.visibility = visibility[index] }
        }
    }

    // A software canvas rejects hardware bitmaps; a picture keeps them and is rendered by the GPU.
    @RequiresApi(Build.VERSION_CODES.P)
    private fun record(decor: View): Bitmap {
        val picture = Picture()
        decor.draw(picture.beginRecording(decor.width, decor.height))
        picture.endRecording()
        return Bitmap.createBitmap(picture, decor.width, decor.height, Bitmap.Config.ARGB_8888)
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

private const val TAG = "Bugeye"

internal enum class ScreenshotAvailability { AVAILABLE, BLOCKED_BY_SECURE_WINDOW, NONE }
