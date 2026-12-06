package dev.bugeye.runtime.storage

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrefsFilesTest {

    @Test
    fun bugeyeOwnFilesAreRecognised() {
        assertTrue(PrefsFiles.isOwn("dev.bugeye.ui"))
        assertFalse(PrefsFiles.isOwn("settings"))
    }

    @Test
    fun frameworkFilesAreSystem() {
        assertTrue(PrefsFiles.isSystem("AwOriginVisitLoggerPrefs"))
        assertTrue(PrefsFiles.isSystem("com.google.android.gms.appid"))
        assertFalse(PrefsFiles.isSystem("settings"))
        assertFalse(PrefsFiles.isSystem("com.example.app_prefs"))
    }
}
