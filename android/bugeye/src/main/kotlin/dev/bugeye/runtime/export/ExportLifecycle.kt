package dev.bugeye.runtime.export

import android.app.Activity
import android.content.Context
import java.io.File
import dev.bugeye.runtime.persist.BugeyeStorage

internal object ExportLifecycle {

    @Volatile
    internal var clock: () -> Long = System::currentTimeMillis

    fun onStart(context: Context) = sweepLater(ExportFiles.directory(context))

    fun onToolsOpening(context: Context, host: Activity?) {
        sweepLater(ExportFiles.directory(context))
        AppSnapshot.capture(host)
    }

    /** The receiver of a share has probably had its turn. */
    fun onHostStopped(context: Context) = sweepLater(ExportFiles.directory(context))

    fun onShared(context: Context, file: File) {
        val directory = ExportFiles.directory(context)
        val wait = file.parentFile?.let(ExportFiles::maxAgeMs) ?: ExportFiles.MAX_AGE_MS
        BugeyeStorage.postDelayed(wait + SWEEP_SLACK_MS) { sweepNow(directory) }
    }

    fun sweepNow(directory: File) = ExportFiles.sweep(directory, clock())

    private fun sweepLater(directory: File) = BugeyeStorage.post { sweepNow(directory) }

    fun onToolsClosed() = AppSnapshot.discard()

    private const val SWEEP_SLACK_MS = 1_000L
}
