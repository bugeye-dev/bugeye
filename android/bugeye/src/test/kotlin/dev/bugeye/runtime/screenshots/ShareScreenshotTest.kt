package dev.bugeye.runtime.screenshots

import dev.bugeye.runtime.export.ShareSessionScreen
import org.junit.Test

internal class ShareScreenshotTest : ScreenshotTest() {

    @Test
    fun shareSession() {
        show("Share session") { ShareSessionScreen() }
        capture("share-session")
    }
}
