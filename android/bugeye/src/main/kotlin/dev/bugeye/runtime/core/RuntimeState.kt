package dev.bugeye.runtime.core

import android.app.Application
import dev.bugeye.BugeyeConfig
import dev.bugeye.links.DevLink
import dev.bugeye.runtime.crashes.CrashLog
import dev.bugeye.runtime.flags.FlagBoard
import dev.bugeye.runtime.mocking.MockBook
import dev.bugeye.runtime.storage.AppPrefsSource
import dev.bugeye.runtime.storage.PrefsSource
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * What the runtime must have ready before [BugeyeHub] exists: the settings, the flags, the mock
 * rules, and the crash log the uncaught-exception handler writes to when a crash lands during
 * `Application.onCreate`.
 */
internal class RuntimeState(
    val flagBoard: FlagBoard,
    val mockBook: MockBook,
    val crashLog: CrashLog,
) {
    // Created in this order: the stores queue their first load on the one I/O thread, so flags and
    // mock rules (which the host reads on its first calls) are loaded before anything else.
    constructor(application: Application) : this(
        FlagBoard(application),
        MockBook(application),
        CrashLog(application),
    ) {
        prefsSource.value = AppPrefsSource(application)
    }

    @Volatile
    var config: BugeyeConfig = BugeyeConfig.Builder().build()

    val links = MutableStateFlow<List<DevLink>>(emptyList())
    val prefsSource = MutableStateFlow<PrefsSource?>(null)
}
