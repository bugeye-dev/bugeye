package dev.bugeye.runtime.screenshots

import dev.bugeye.runtime.core.HubScreen
import org.junit.Test

internal class HubScreenshotTest : ScreenshotTest() {

    @Test
    fun hub() {
        show(title = null) { HubScreen() }
        capture("hub")
    }
}
