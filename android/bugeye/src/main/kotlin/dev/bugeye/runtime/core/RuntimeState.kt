package dev.bugeye.runtime.core

import android.app.Application
import dev.bugeye.BugeyeConfig
import dev.bugeye.links.DevLink
import dev.bugeye.runtime.crashes.CrashLog
import dev.bugeye.runtime.flags.FlagBoard
import dev.bugeye.storage.PrefsSource
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * What the runtime must have ready before [BugeyeHub] exists: the settings, the flags, and the
 * crash log the uncaught-exception handler writes to when a crash lands during `Application.onCreate`.
 */
internal class RuntimeState(val application: Application) {

    @Volatile
    var config: BugeyeConfig = BugeyeConfig()

    // Created first: the store queues its first load on the one I/O thread, so the flags (which the
    // host reads on its first calls) are loaded before anything else.
    val flagBoard = FlagBoard(application)
    val crashLog: CrashLog by lazy { CrashLog(application) }

    val links = MutableStateFlow<List<DevLink>>(emptyList())
    val prefsSource = MutableStateFlow<PrefsSource?>(null)
}
