package dev.bugeye.runtime.export

import android.app.Activity
import android.content.Context
import java.io.File
import dev.bugeye.runtime.persist.BugeyeStorage

/** The few moments in the tools' life that exports care about. */
internal object ExportLifecycle {

    /** The time source for ages; tests replace it. */
    @Volatile
    internal var clock: () -> Long = System::currentTimeMillis

    /** Bugeye started: delete exports that are past their age. A younger one may still be being read. */
    fun onStart(context: Context) = sweepLater(ExportFiles.directory(context))

    /** The tools are about to open over [host]: take the screenshot, and delete exports that are old by now. */
    fun onToolsOpening(context: Context, host: Activity?) {
        sweepLater(ExportFiles.directory(context))
        AppSnapshot.capture(host)
    }

    /** An activity of the app stopped: the receiver of a share has probably had its turn. */
    fun onHostStopped(context: Context) = sweepLater(ExportFiles.directory(context))

    /** [file] was just handed to the share sheet: sweep again once it is past its age. */
    fun onShared(context: Context, file: File) {
        val directory = ExportFiles.directory(context)
        val wait = file.parentFile?.let(ExportFiles::maxAgeMs) ?: ExportFiles.MAX_AGE_MS
        BugeyeStorage.postDelayed(wait + SWEEP_SLACK_MS) { sweepNow(directory) }
    }

    /** Deletes what is past its age in [directory], by [clock]. Any thread. */
    fun sweepNow(directory: File) = ExportFiles.sweep(directory, clock())

    private fun sweepLater(directory: File) = BugeyeStorage.post { sweepNow(directory) }

    /** The tools closed for good (not a rotation). */
    fun onToolsClosed() = AppSnapshot.discard()

    private const val SWEEP_SLACK_MS = 1_000L
}
