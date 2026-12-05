package dev.bugeye.runtime.export

import android.app.Activity
import android.content.Context
import dev.bugeye.runtime.persist.BugeyeStorage

/** The few moments in the tools' life that exports care about. */
internal object ExportLifecycle {

    /** Bugeye started: nothing from an earlier run is still being shared. */
    fun onStart(context: Context) {
        val directory = ExportFiles.directory(context)
        BugeyeStorage.post { ExportFiles.sweepAll(directory) }
    }

    /** The tools are about to open over [host]: take the screenshot, and delete exports that are old by now. */
    fun onToolsOpening(context: Context, host: Activity?) {
        val directory = ExportFiles.directory(context)
        BugeyeStorage.post { ExportFiles.sweepOlder(directory) }
        AppSnapshot.capture(host)
    }

    /** The tools closed for good (not a rotation). */
    fun onToolsClosed() = AppSnapshot.discard()
}
