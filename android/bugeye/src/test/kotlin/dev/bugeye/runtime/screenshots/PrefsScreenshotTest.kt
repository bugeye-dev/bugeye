package dev.bugeye.runtime.screenshots

import dev.bugeye.runtime.storage.PrefEntry
import dev.bugeye.runtime.storage.PrefStoreLabel
import dev.bugeye.runtime.storage.PrefType
import dev.bugeye.runtime.storage.PrefsEditorContent
import dev.bugeye.runtime.storage.PrefsEditorState
import org.junit.Test

internal class PrefsScreenshotTest : ScreenshotTest() {

    private val settings = PrefStoreLabel("settings", "DataStore")

    private val state = PrefsEditorState(
        entries = listOf(
            PrefEntry("session/auth_token", PrefType.STRING, "eyJhbGciOiJIUzI1NiJ9"),
            PrefEntry("shopfront_prefs/greeting", PrefType.STRING, "Welcome back"),
            PrefEntry("shopfront_prefs/launch_count", PrefType.INT, 12),
            PrefEntry("com.google.android.gms.appid/fid", PrefType.STRING, "fJ3k"),
            PrefEntry("dark_mode", PrefType.BOOLEAN, true, settings),
            PrefEntry("font_scale", PrefType.FLOAT, 1.15f, settings),
            PrefEntry("last_sync", PrefType.LONG, 1_767_225_600_000L, settings),
            PrefEntry("sync_interval", PrefType.INT, 30, settings),
            PrefEntry("topics", PrefType.STRING_SET, setOf("deals", "orders"), settings),
        ),
    )

    private fun screen() = show("Preferences") { PrefsEditorContent(state, dispatch = {}) }

    @Test
    fun withADataStore() {
        screen()
        capture("prefs-datastore")
    }

    @Test
    fun withADataStoreDark() {
        useDark()
        screen()
        capture("prefs-datastore")
    }
}
