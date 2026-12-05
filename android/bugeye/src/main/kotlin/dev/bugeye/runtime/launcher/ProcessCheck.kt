package dev.bugeye.runtime.launcher

import android.app.Application
import android.os.Build
import java.io.File

/**
 * The runtime starts only in the app's main process. Its files and preferences have no
 * cross-process locking, so a second copy in a `:push` or `:web` process would corrupt them.
 */
internal object ProcessCheck {

    /** True when [processName] is the main process, whose name is the package name. */
    fun isMainProcess(processName: String?, packageName: String): Boolean = processName == packageName

    /** The name of the current process, or null when it cannot be told. */
    fun currentProcessName(): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) return Application.getProcessName()
        return runCatching {
            File("/proc/self/cmdline").readBytes().takeWhile { it != 0.toByte() }.toByteArray().toString(Charsets.UTF_8)
        }.getOrNull()?.takeIf { it.isNotEmpty() }
    }
}
