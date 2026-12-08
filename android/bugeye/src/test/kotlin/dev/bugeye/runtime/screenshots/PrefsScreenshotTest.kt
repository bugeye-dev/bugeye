package dev.bugeye.runtime.screenshots

import dev.bugeye.runtime.storage.EncryptedPrefsFile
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

    private val encryptedState = PrefsEditorState(
        entries = listOf(PrefEntry("shopfront_prefs/greeting", PrefType.STRING, "Welcome back")),
        encrypted = listOf(
            EncryptedPrefsFile(
                "secure_prefs",
                listOf(
                    PrefEntry(
                        "secure_prefs/__androidx_security_crypto_encrypted_prefs_key_keyset__",
                        PrefType.STRING,
                        "12a9",
                    ),
                    PrefEntry("secure_prefs/AXlq8dZ0Pm31KvR2", PrefType.STRING, "Ab9xQ"),
                    PrefEntry("secure_prefs/Zk3pQ91LmN0aRt", PrefType.STRING, "Zz81Lw"),
                ),
            ),
        ),
    )

    private val opaqueState = PrefsEditorState(
        entries = listOf(PrefEntry("shopfront_prefs/greeting", PrefType.STRING, "Welcome back")),
        encrypted = listOf(
            EncryptedPrefsFile(
                "90bd96d1c0b3dbe341cc5a33f37a1b2c4d5e6f708192a3b4",
                List(263) {
                    PrefEntry("90bd96d1c0b3dbe341cc5a33f37a1b2c4d5e6f708192a3b4/k$it", PrefType.STRING, "xrrvXh5P")
                },
                opaque = true,
            ),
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

    @Test
    fun withAnEncryptedFile() {
        show("Preferences") { PrefsEditorContent(encryptedState, dispatch = {}) }
        capture("prefs-encrypted")
    }

    @Test
    fun withAnEncryptedFileDark() {
        useDark()
        show("Preferences") { PrefsEditorContent(encryptedState, dispatch = {}) }
        capture("prefs-encrypted")
    }

    @Test
    fun withAnOpaqueFile() {
        show("Preferences") { PrefsEditorContent(opaqueState, dispatch = {}) }
        capture("prefs-encrypted-opaque")
    }
}
