package dev.bugeye.runtime.export

import android.app.Activity
import android.content.Context
import dev.bugeye.runtime.launcher.BugeyeHostActivity
import dev.bugeye.runtime.persist.BugeyeStorage
import java.io.File
import java.lang.ref.WeakReference

internal object ExportLifecycle {

    @Volatile
    internal var clock: () -> Long = System::currentTimeMillis

    fun onStart(context: Context) = sweepLater(context)

    /** The app screen last in front. Main thread only. */
    private var lastHost: WeakReference<Activity>? = null

    fun onHostResumed(activity: Activity) {
        if (activity !is BugeyeHostActivity) lastHost = WeakReference(activity)
    }

    fun onHostDestroyed(activity: Activity) {
        if (lastHost?.get() === activity) lastHost = null
    }

    /** Opened from inside the app; [host] is the screen in front, when known. */
    fun onToolsOpening(context: Context, host: Activity?) {
        sweepLater(context)
        if (host != null) AppSnapshot.capture(host) else AppSnapshot.capture(lastHost?.get(), live = false)
    }

    /** Opened from the notification or shortcut: the paused screen's window may still show the bubble, so it is drawn. */
    fun onToolsStarted(context: Context) {
        sweepLater(context)
        AppSnapshot.capture(lastHost?.get(), live = false)
    }

    /** The receiver of a share has probably had its turn. */
    fun onHostStopped(context: Context) = sweepLater(context)

    fun onShared(context: Context, file: File) {
        val wait = file.parentFile?.let(ExportFiles::maxAgeMs) ?: ExportFiles.MAX_AGE_MS
        BugeyeStorage.postDelayed(wait + SWEEP_SLACK_MS) { sweepNow(ExportFiles.directory(context)) }
    }

    fun sweepNow(directory: File) = ExportFiles.sweep(directory, clock())

    /** The cache directory is resolved on the storage thread; asking for it can touch the disk. */
    private fun sweepLater(context: Context) = BugeyeStorage.post { sweepNow(ExportFiles.directory(context)) }

    fun onToolsClosed() = AppSnapshot.discard()

    private const val SWEEP_SLACK_MS = 1_000L
}
