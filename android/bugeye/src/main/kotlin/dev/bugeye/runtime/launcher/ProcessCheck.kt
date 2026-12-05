package dev.bugeye.runtime.launcher

import android.app.Application
import android.os.Build
import java.io.File

/** Files and preferences have no cross-process locking, so a `:push` process must not start it. */
internal object ProcessCheck {

    fun isMainProcess(processName: String?, packageName: String): Boolean = processName == packageName

    fun currentProcessName(): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) return Application.getProcessName()
        return runCatching {
            File("/proc/self/cmdline").readBytes().takeWhile { it != 0.toByte() }.toByteArray().toString(Charsets.UTF_8)
        }.getOrNull()?.takeIf { it.isNotEmpty() }
    }
}
