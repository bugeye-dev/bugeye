package dev.bugeye.runtime.core

import android.app.Application
import dev.bugeye.BugeyeConfig
import dev.bugeye.links.DevLink
import dev.bugeye.preferences.PreferenceStore
import dev.bugeye.runtime.crashes.CrashLog
import dev.bugeye.runtime.flags.FlagBoard
import dev.bugeye.runtime.mocking.MockBook
import dev.bugeye.runtime.storage.AppPrefsSource
import dev.bugeye.runtime.storage.PrefsSource
import dev.bugeye.runtime.tools.ToolRegistry
import kotlinx.coroutines.flow.MutableStateFlow

/** What must exist before [BugeyeHub], including the crash log for `Application.onCreate` crashes. */
internal class RuntimeState(val flagBoard: FlagBoard, val mockBook: MockBook, val crashLog: CrashLog) {
    // Order matters: stores queue their first load on one I/O thread, so flags and mock rules go first.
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
    val preferenceStores = MutableStateFlow<List<PreferenceStore>>(emptyList())
    val tools = ToolRegistry()
}
